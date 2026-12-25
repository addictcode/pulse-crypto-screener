"""
How lively is a pair, and the market, right now? The numbers behind dev.pulse.market.Liveness:
which window to call "usual", where a pair counts as waking up, where the market is calm or lively.

    python3 research/liveness.py            # 150 pairs, 2026-11-01 .. 2026-11-30, about a minute from the cache

A pair's liveness is the study's measure (oi_funding.py) turned to the past: the size of the last
hour's move over the average size of an hour's move in the window before it. 1 is an ordinary hour.
Read every 5 minutes, as the server keeps it. The thresholds come from the first half of the
period, the second half only checks them. It says how much the price moves, never where.
"""
from __future__ import annotations

import argparse
from concurrent.futures import ProcessPoolExecutor
from datetime import date, timedelta

import numpy as np
import pandas as pd

import archive

STEP = 5                        # minutes between the closes the server keeps
HOUR = 60 // STEP
WINDOWS = (6, 12, 24, 72)       # hours
CHOSEN = 24
MIN_VOLUME_24H = 5_000_000
WARMUP_DAYS = 4                 # the longest window and the hour before it
WAKING = (2.0, 2.5, 3.0, 4.0)
# dev.pulse.market.Liveness
TAKEN = "sum of moves / sum of usual"
CALM_BELOW, LIVELY_FROM, STICKY = 0.7, 1.15, 0.05


def usual(moves: pd.Series, hours: int) -> pd.Series:
    """The average size of an hour's move, over hours that ended before the last hour began."""
    n = hours * HOUR
    return moves.shift(HOUR).rolling(n, min_periods=n // 2).mean()


def words(series: pd.Series, calm: float, lively: float) -> np.ndarray:
    """0 calm, 1 usual, 2 lively; a word stays until the number is STICKY past its border."""
    out, word = [], 1
    for v in series:
        word = 0 if v < calm + STICKY * (word == 0) else 2 if v >= lively - STICKY * (word == 2) else 1
        out.append(word)
    return np.array(out)


def pair(job: tuple[str, date, date]) -> pd.DataFrame:
    symbol, start, end = job
    c = archive.candles(symbol, start - timedelta(days=WARMUP_DAYS), end)
    close = pd.Series(c["close"])
    vol24 = pd.Series(c["qv"]).rolling(1440, min_periods=1440).sum()
    at = np.arange(STEP - 1, len(close), STEP)
    close, vol24 = close.iloc[at].reset_index(drop=True), vol24.iloc[at].reset_index(drop=True)
    moves = (close / close.shift(HOUR) - 1).abs() * 100
    out = pd.DataFrame({"t": c["t"][at] + 60_000, "move": moves, "liquid": vol24 >= MIN_VOLUME_24H})
    for w in WINDOWS:
        out[f"u{w}"] = usual(moves, w)
    out["next"] = moves.shift(-HOUR)
    out["day_ahead"] = moves.shift(-HOUR).rolling(24 * HOUR).mean().shift(-24 * HOUR + 1)
    out["symbol"] = symbol
    first = np.datetime64(start.isoformat()).astype("datetime64[ms]").astype(np.int64)
    return out[(out["t"] > first) & out["liquid"]]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--pairs", type=int, default=150)
    parser.add_argument("--start", type=date.fromisoformat, default=date(2026, 11, 1))
    parser.add_argument("--end", type=date.fromisoformat, default=date(2026, 11, 30))
    parser.add_argument("--workers", type=int, default=4)
    args = parser.parse_args()

    ranked = archive.rank_by_volume(archive.crypto_symbols(), args.end)
    symbols = [s for s, volume in ranked[: args.pairs] if volume > 0]
    # the days before the period come from the cache of the other studies or as daily files
    archive.prefetch(symbols, args.start - timedelta(days=WARMUP_DAYS), args.end)
    with ProcessPoolExecutor(args.workers) as pool:
        rows = pd.concat(pool.map(pair, [(s, args.start, args.end) for s in symbols]), ignore_index=True)
    half = rows["t"].min() + (rows["t"].max() - rows["t"].min()) // 2
    print(f"{rows['symbol'].nunique()} pairs, {args.start} .. {args.end}, {len(rows)} readings\n")

    print("The window: how far 'usual' is from what an hour turns out to be over the next 24 hours")
    print("| Window | typical miss | share off by more than 2x |\n|---|---:|---:|")
    whole = rows.dropna(subset=[f"u{w}" for w in WINDOWS] + ["day_ahead"])
    whole = whole[(whole["day_ahead"] > 0) & (whole[[f"u{w}" for w in WINDOWS]] > 0).all(axis=1)]
    for w in WINDOWS:
        miss = np.log(whole[f"u{w}"] / whole["day_ahead"]).abs()
        print(f"| {w} h | x{np.exp(miss.median()):.2f} | {(miss > np.log(2)).mean():.1%} |")

    rows["live"] = rows["move"] / rows[f"u{CHOSEN}"]
    rows["after"] = rows["next"] / rows[f"u{CHOSEN}"]
    rows = rows[np.isfinite(rows["live"])]
    halves = {"first": rows[rows["t"] <= half], "second": rows[rows["t"] > half]}

    print("\nA pair: how often it is this lively, and how lively the hour after is")
    print("| Liveness at least | half | share of readings | pairs at once, median | the next hour, mean | median |\n|---|---|---:|---:|---:|---:|")
    for level in WAKING:
        for name, part in halves.items():
            hot = part[part["live"] >= level]
            at_once = hot.groupby("t").size().reindex(part["t"].unique(), fill_value=0)
            print(f"| {level} | {name} | {len(hot) / len(part):.1%} | {at_once.median():.0f} | x{hot['after'].mean():.2f} | x{hot['after'].median():.2f} |")
    for name, part in halves.items():
        print(f"all readings, {name}: next hour mean x{part['after'].mean():.2f}, median x{part['after'].median():.2f}")

    print("\nThe market: one number from all pairs, by how it is taken")
    print("| Taken as | half | 5% | 25% | 50% | 75% | 95% | changes of word a day |\n|---|---|---:|---:|---:|---:|---:|---:|")
    grouped = rows.groupby("t")
    taken = {
        "mean of pairs": grouped["live"].mean(),
        "mean, a pair capped at 5": rows.assign(live=rows["live"].clip(upper=5)).groupby("t")["live"].mean(),
        "median of pairs": grouped["live"].median(),
        TAKEN: grouped["move"].sum() / grouped[f"u{CHOSEN}"].sum(),
    }
    for label, series in taken.items():
        low, high = series[series.index <= half].quantile([0.25, 0.75])
        for name, part in {"first": series[series.index <= half], "second": series[series.index > half]}.items():
            q = part.quantile([0.05, 0.25, 0.5, 0.75, 0.95])
            word = words(part, CALM_BELOW, LIVELY_FROM) if label == TAKEN else np.digitize(part, [low, high])
            print(f"| {label} | {name} | " + " | ".join(f"{v:.2f}" for v in q) + f" | {np.count_nonzero(np.diff(word)) / (len(part) / (24 * HOUR)):.0f} |")
        second = series[series.index > half]
        if label == TAKEN:
            word = words(second, CALM_BELOW, LIVELY_FROM)
            print(f"  as the site says it, second half: calm {(word == 0).mean():.0%}, usual {(word == 1).mean():.0%}, lively {(word == 2).mean():.0%}")
        print(f"  quarters of the first half: {low:.2f}, {high:.2f}; in the second half calm {(second < low).mean():.0%}, lively {(second >= high).mean():.0%}")


if __name__ == "__main__":
    main()
