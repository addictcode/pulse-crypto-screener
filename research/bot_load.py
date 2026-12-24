"""
How many messages a day does the bot send on each preset? A replay of PUMP, DUMP, VOLUME and
OPEN_INTEREST on the archive (oi_funding.py), filtered as Presets.java does and paced as Pace.java.

    python3 research/bot_load.py                      # 150 pairs, 2026-11-01 .. 2026-11-30

Prints a table for the median day, the busiest day and its busiest hour, before and after the pace. Liquidations and walls are
not in the archive and funding is left out of the presets that have it off, so the real numbers are
higher; nothing here is about where the price goes.
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import date, timedelta
from pathlib import Path

import pandas as pd

import archive
import oi_funding

# Presets.java: type -> multiple of the floor
PRESETS = {
    "calm": {"pump": 2.0, "dump": 2.0},
    "normal": {"pump": 1.0, "dump": 1.0, "volume": 1.0, "oi": 1.0},
    "all": {"pump": 1.0, "dump": 1.0, "volume": 1.0, "oi": 1.0, "funding": 1.0},
}
# Pace.java
BURST = 4                   # messages an hour that go at once
HOUR_MS = 3_600_000
GAP_MS = 15 * 60_000        # after them, one message at most this often


def wanted(signals: pd.DataFrame, preset: str) -> list[int]:
    keep = pd.Series(False, index=signals.index)
    for kind, factor in PRESETS[preset].items():
        keep |= (signals["type"] == kind) & (signals["value"] >= oi_funding.FLOORS[kind] * factor)
    return sorted(signals.loc[keep, "t"])


def paced(times: list[int]) -> list[int]:
    """When messages leave: the first BURST of an hour at once, then what fires within the gap goes as one."""
    sent: list[int] = []
    held = False

    def free(now: int) -> int:
        busy = len(sent) >= BURST and sent[-BURST] > now - HOUR_MS
        return sent[-1] + GAP_MS if busy else now

    for t in times:
        if held and sent[-1] + GAP_MS <= t:
            sent.append(sent[-1] + GAP_MS)
            held = False
        if held or free(t) > t:
            held = True
        else:
            sent.append(t)
    if held:
        sent.append(sent[-1] + GAP_MS)
    return sent


def busiest_hour(times: list[int]) -> int:
    best = start = 0
    for end, t in enumerate(times):
        while times[start] <= t - 3_600_000:
            start += 1
        best = max(best, end - start + 1)
    return best


def table(signals: pd.DataFrame) -> list[str]:
    def day_of(t: int) -> date:
        return pd.Timestamp(t, unit="ms", tz="UTC").date()

    days = sorted({day_of(t) for t in signals["t"]})
    lines = [f"Дней: {len(days)}, {days[0]} .. {days[-1]}. Бурный день у каждого пресета свой.", "",
             "| Пресет | Обычный день | Обычный со склейкой | Бурный день | Бурный со склейкой | Бурный час | Бурный час со склейкой |",
             "|---|---:|---:|---:|---:|---:|---:|"]
    for preset in PRESETS:
        times = wanted(signals, preset)
        out = paced(times)
        per_day, paced_day = (pd.Series([day_of(t) for t in x]).value_counts().reindex(days, fill_value=0) for x in (times, out))
        stormy = per_day.idxmax()
        raw = [t for t in times if day_of(t) == stormy]
        glued = [t for t in out if day_of(t) == stormy]
        lines.append(f"| {preset} | {per_day.median():.0f} | {paced_day.median():.0f} | {len(raw)} ({stormy:%d.%m}) | {len(glued)} | {busiest_hour(raw)} | {busiest_hour(glued)} |")
    return lines


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--pairs", type=int, default=150, help="most liquid crypto perpetuals on the last day")
    parser.add_argument("--start", type=date.fromisoformat, default=date(2026, 11, 1))
    parser.add_argument("--end", type=date.fromisoformat, default=date(2026, 11, 30))
    parser.add_argument("--save", type=Path, help="keep the replayed signals in this CSV, and read them from it next time")
    args = parser.parse_args()
    if args.save and args.save.exists():
        signals = pd.read_csv(args.save)
    else:
        ranked = archive.rank_by_volume(archive.crypto_symbols(), args.end)
        symbols = [s for s, volume in ranked[: args.pairs] if volume > 0]
        archive.prefetch(symbols, args.start - timedelta(days=2), args.end)
        # a small file per pair and day, slow one at a time
        with ThreadPoolExecutor(24) as pool:
            list(pool.map(lambda x: archive.open_interest(x, args.start - timedelta(days=2), args.end), symbols))
        signals = oi_funding.replay(symbols, args.start, args.end)
        if args.save:
            signals.to_csv(args.save, index=False)
    print("\n".join(table(signals)))


if __name__ == "__main__":
    main()
