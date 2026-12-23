import {
  CandlestickSeries,
  createChart,
  createSeriesMarkers,
  HistogramSeries,
  LineStyle,
  type IChartApi,
  type IPriceLine,
  type ISeriesApi,
  type ISeriesMarkersPluginApi,
  type SeriesMarker,
  type Time,
  type UTCTimestamp,
} from 'lightweight-charts';

import type { Alerts } from './alerts';
import { candles, positioning } from './api';
import { DrawLayer, type ToolId } from './draw';
import { base, priceDigits, px, usd } from './format';
import { t } from './i18n';
import { ICONS, type IconName } from './icons';
import { IndicatorMenu, renderBacktest } from './indicator-menu';
import { setupsStrategy, type Trade } from './indicators';
import type { Market } from './market';
import { load, save } from './storage';
import { flowOn, Studies, type BacktestLine } from './studies';
import type { CandleDto, Liquidation, Signal } from './types';

export const INTERVALS: Record<string, number> = { '1m': 60, '5m': 300, '15m': 900, '1h': 3600, '4h': 14_400, '1d': 86_400 };
/** Enough for a 200-bar average to settle and still leave strategies hundreds of bars to trade. */
const HISTORY = 1000;
export const CHART_FONT = '"Onest Variable", system-ui, sans-serif';

/** The drawing toolbar, top to bottom. */
const TOOLS: Array<[ToolId, IconName, string]> = [
  ['trend', 'trend', t('Trend line')],
  ['ray', 'ray', t('Ray')],
  ['hline', 'hline', t('Horizontal level')],
  ['rect', 'rect', t('Zone')],
  ['fib', 'fib', t('Fibonacci retracement')],
  ['measure', 'measure', t('Ruler: change, bars and time between two points')],
];
/** The key that takes each tool, shown in its hint (see TOOL_KEYS in draw.ts). */
const TOOL_KEY: Record<ToolId, string> = { trend: 'T', ray: 'R', hline: 'H', rect: 'Z', fib: 'X', measure: 'M' };
const MIN_MARKER_USD = 5_000;

const css = (name: string) => getComputedStyle(document.documentElement).getPropertyValue(name).trim();

export interface Bar {
  time: UTCTimestamp;
  open: number;
  high: number;
  low: number;
  close: number;
}

/**
 * The forming candle after a new price. Once its interval is over a new one opens at the last
 * close, so there is no visual gap before the next history load.
 */
export function liveBar(last: Bar, price: number, step: number, nowSec: number): Bar {
  if (nowSec >= last.time + step) {
    const time = (Math.floor(nowSec / step) * step) as UTCTimestamp;
    return { time, open: last.close, high: price, low: price, close: price };
  }
  return { ...last, close: price, high: Math.max(last.high, price), low: Math.min(last.low, price) };
}

/**
 * History comes from /api/candles once per symbol and timeframe; after that the forming
 * candle follows the live price from the market stream, and liquidations of this pair
 * are pinned to the candle they happened in.
 */
export class PriceChart {
  private readonly el = document.getElementById('chart')!;
  private readonly tfEl = document.getElementById('tf')!;
  private readonly backtestEl = document.getElementById('bt')!;
  private readonly toolsEl = document.getElementById('tools')!;
  private readonly draw: DrawLayer;
  /** Open times of the candles on screen, in seconds: the drawings' time axis. */
  private times: number[] = [];
  private readonly menu: IndicatorMenu;
  private studies: Studies | null = null;
  /** The candles on screen with volume, which the indicators read; the last one is live. */
  private history: CandleDto[] = [];
  private chart: IChartApi | null = null;
  private candles: ISeriesApi<'Candlestick'> | null = null;
  private markers: ISeriesMarkersPluginApi<Time> | null = null;
  private markerList: SeriesMarker<Time>[] = [];
  private lastBar: Bar | null = null;
  private wallLines = new Map<string, IPriceLine>();
  private alertLines = new Map<number, IPriceLine>();
  private positioningKey = '';
  private positioningAt = 0;
  private symbol = '';
  private interval = load('interval', '5m');
  private request = 0;

  private readonly market: Market;
  private readonly alerts: Alerts;
  /** The trade Pulse Setups holds on this chart, if any: what the position size is worked out for. */
  private planTrade: Trade | null = null;
  private scanning = false;
  /** Set by the page: a pair picked from the scan results. */
  onPick: (symbol: string) => void = () => undefined;
  /** A shared moment to show (unix seconds): centred and marked once the chart has loaded. */
  private moment: number | null = null;
  /** The candle last clicked on, the moment a share link points at. */
  private clicked: number | null = null;

  constructor(market: Market, alerts: Alerts) {
    this.market = market;
    this.alerts = alerts;
    alerts.changed.on(() => this.syncAlerts());
    this.draw = new DrawLayer(this.el, () => this.renderTools());
    this.renderTools();
    const risk = document.getElementById('plan-risk') as HTMLInputElement;
    risk.value = String(load('planRisk', 50));
    risk.addEventListener('input', () => {
      const value = Number(risk.value.replace(',', '.'));
      if (Number.isFinite(value) && value > 0) save('planRisk', value);
      this.renderSize();
    });
    const scale = document.getElementById('plan-scale') as HTMLInputElement;
    scale.checked = load('planScale', false);
    scale.addEventListener('change', () => {
      save('planScale', scale.checked);
      this.studies?.setScaleOut(scale.checked);
    });
    document.getElementById('plan-scan')!.addEventListener('click', () => void this.scan());
    document.getElementById('plan-found')!.addEventListener('click', (e) => {
      const hit = (e.target as HTMLElement).closest<HTMLElement>('[data-sym]');
      if (hit) this.onPick(hit.dataset.sym!);
    });
    this.toolsEl.addEventListener('click', (e) => {
      const button = (e.target as HTMLElement).closest<HTMLButtonElement>('button');
      if (!button || button.disabled) return;
      if (button.dataset.act === 'magnet') this.draw.toggleMagnet();
      else if (button.dataset.act === 'keep') this.draw.toggleKeep();
      else if (button.dataset.act === 'delete') this.draw.deleteSelected();
      else if (button.dataset.act === 'clear') this.draw.clear();
      else this.draw.setTool((button.dataset.tool as ToolId) || null);
    });
    this.menu = new IndicatorMenu((ids) => {
      this.studies?.setEnabled(ids);
      void this.loadPositioning();
    });
    // the exchange refreshes these statistics every few minutes
    setInterval(() => void this.loadPositioning(), 60_000);
    this.renderTimeframes();
    this.tfEl.addEventListener('click', (e) => {
      const button = (e.target as HTMLElement).closest<HTMLElement>('[data-tf]');
      if (button) this.setTimeframe(button.dataset.tf!);
    });
    market.delta.on((changes) => {
      const mine = changes.find(([, next]) => next.symbol === this.symbol);
      if (mine) this.tick(mine[1].price);
    });
    market.wallsUpdated.on(() => this.syncWalls());
    market.newSignals.on((fresh) => {
      const mine = fresh.filter((s) => s.symbol === this.symbol);
      if (mine.length) this.addSignalMarkers(mine);
    });
    market.newLiquidations.on((items) => {
      const mine = items.filter((l) => l.symbol === this.symbol);
      if (mine.length) this.addLiquidationMarkers(mine);
    });
  }

  show(symbol: string) {
    if (symbol === this.symbol) return;
    this.symbol = symbol;
    this.draw.setSymbol(symbol);
    void this.load();
  }

  private onBacktest(lines: BacktestLine[]) {
    renderBacktest(this.backtestEl, lines);
    const setups = lines.find((l) => l.id === 'setups');
    document.getElementById('plan-tools')!.hidden = !setups;
    this.planTrade = setups?.result.open ?? null;
    this.renderSize();
  }

  /** How much to buy or sell so that the stop costs exactly the chosen sum. */
  private renderSize() {
    const out = document.getElementById('plan-size')!;
    const risk = load('planRisk', 50);
    const trade = this.planTrade;
    if (!trade) {
      out.textContent = '';
      return;
    }
    const quantity = risk / Math.abs(trade.entry - trade.stop);
    out.textContent = t('size {q} {coin}, {usd} at entry', {
      q: quantity >= 100 ? quantity.toFixed(0) : quantity.toPrecision(3),
      coin: base(this.symbol),
      usd: usd(quantity * trade.entry),
    });
  }

  /**
   * Runs Pulse Setups over the most traded pairs on the current timeframe and lists the ones with
   * a trade open, newest first. A few pairs at a time: candles and exchange statistics come from
   * the same API as the chart's own.
   */
  private async scan() {
    if (this.scanning) return;
    this.scanning = true;
    const found = document.getElementById('plan-found')!;
    const button = document.getElementById('plan-scan') as HTMLButtonElement;
    button.disabled = true;
    const symbols = [...this.market.rows.values()].sort((a, b) => b.vol24h - a.vol24h).slice(0, 30).map((r) => r.symbol);
    const interval = this.interval;
    const hits: Array<{ symbol: string; trade: Trade; age: number }> = [];
    let done = 0;
    const next = async (): Promise<void> => {
      const symbol = symbols.shift();
      if (!symbol) return;
      try {
        const [bars, flow] = await Promise.all([candles(symbol, interval, HISTORY), positioning(symbol, interval)]);
        const open = setupsStrategy(bars, flowOn(bars, flow), load('planScale', false)).open;
        if (open) hits.push({ symbol, trade: open, age: bars.length - 1 - open.entryIndex });
      } catch {
        // one pair that did not load is not worth failing the scan for
      }
      found.textContent = t('scanning {n} of {m}', { n: ++done, m: 30 });
      return next();
    };
    await Promise.all([next(), next(), next(), next()]);
    hits.sort((a, b) => a.age - b.age);
    found.innerHTML = hits.length
      ? hits
          .map(
            ({ symbol, trade, age }) =>
              `<button type="button" data-sym="${symbol}"><b>${base(symbol)}</b><span class="${trade.dir === 1 ? 'up' : 'down'}">${trade.dir === 1 ? t('Long') : t('Short')}</span><span class="${trade.r >= 0 ? 'up' : 'down'}">${trade.r >= 0 ? '+' : ''}${trade.r.toFixed(1)}R</span><span class="mute">${t('{n} bars ago', { n: age })}</span></button>`,
          )
          .join('')
      : `<span class="mute">${t('No open setups on {tf} among them right now', { tf: interval })}</span>`;
    button.disabled = false;
    this.scanning = false;
  }

  /**
   * The chart as a picture: every pane, the drawings on top and a caption saying what and when,
   * so the file still makes sense in a chat a week later.
   */
  snapshot(): { canvas: HTMLCanvasElement; name: string } | null {
    if (!this.chart || !this.symbol) return null;
    const shot = this.chart.takeScreenshot();
    const scale = shot.width / Math.max(1, this.el.clientWidth);
    const head = Math.round(34 * scale);
    const canvas = document.createElement('canvas');
    canvas.width = shot.width;
    canvas.height = shot.height + head;
    const ctx = canvas.getContext('2d')!;
    const token = (name: string) => getComputedStyle(document.documentElement).getPropertyValue(name).trim();
    ctx.fillStyle = token('--bg-0') || '#0b0e13';
    ctx.fillRect(0, 0, canvas.width, canvas.height);
    ctx.drawImage(shot, 0, head);
    ctx.drawImage(this.draw.image, 0, head, shot.width, shot.height);

    const now = new Date();
    const stamp = now.toISOString().slice(0, 16).replace('T', ' ');
    const family = '"Onest Variable", system-ui, sans-serif';
    const pad = 12 * scale;
    ctx.textBaseline = 'middle';
    ctx.fillStyle = token('--ink') || '#e6e9ef';
    ctx.font = `600 ${14 * scale}px ${family}`;
    ctx.fillText(this.symbol, pad, head / 2);
    const afterSymbol = pad + ctx.measureText(this.symbol).width + 10 * scale;
    ctx.fillStyle = token('--ink-2') || '#9aa3b2';
    ctx.font = `500 ${12 * scale}px ${family}`;
    ctx.fillText(`${this.interval}  Binance perpetual`, afterSymbol, head / 2);
    ctx.textAlign = 'right';
    // where it came from, so a picture passed around still leads back: the address and the mark
    const where = `${location.host}  ${stamp} UTC`;
    ctx.fillText(where, canvas.width - pad, head / 2);
    const markX = canvas.width - pad - ctx.measureText(where).width - 14 * scale;
    ctx.fillStyle = token('--ink') || '#e6e9ef';
    ctx.font = `600 ${13 * scale}px ${family}`;
    ctx.fillText('Pulse', markX, head / 2);
    const logoX = markX - ctx.measureText('Pulse').width - 16 * scale;
    const r = 7 * scale;
    ctx.strokeStyle = token('--ink') || '#e6e9ef';
    ctx.lineWidth = 1.4 * scale;
    ctx.beginPath();
    for (let i = 0; i < 6; i++) {
      const angle = Math.PI / 3 * i - Math.PI / 2;
      ctx[i ? 'lineTo' : 'moveTo'](logoX + r * Math.cos(angle), head / 2 + r * Math.sin(angle));
    }
    ctx.closePath();
    ctx.stroke();
    return { canvas, name: `pulse-${this.symbol}-${this.interval}-${stamp.replace(/[: ]/g, '')}.png` };
  }

  setTimeframe(interval: string) {
    if (!(interval in INTERVALS) || interval === this.interval) return;
    this.interval = interval;
    save('interval', interval);
    this.renderTimeframes();
    if (this.symbol) void this.load();
  }

  get timeframe() {
    return this.interval;
  }

  /** Cursor, the drawing tools, then delete and clear. */
  private renderTools() {
    const tool = this.draw.tool;
    // a key picks a tool with the tools put away: the button shows that one is in hand
    document.getElementById('tools-btn')!.classList.toggle('armed', tool !== null);
    const button = (attrs: string, icon: IconName, label: string, pressed?: boolean) =>
      `<button type="button" ${attrs} title="${label}" aria-label="${label}"${pressed === undefined ? '' : ` aria-pressed="${pressed}"`}>${ICONS[icon]}</button>`;
    this.toolsEl.innerHTML =
      button('data-tool=""', 'cursor', t('Cursor: select and move drawings'), tool === null) +
      TOOLS.map(([id, icon, label]) => button(`data-tool="${id}"`, icon, `${label} (${TOOL_KEY[id]})`, tool === id)).join('') +
      '<hr>' +
      button('data-act="magnet"', 'magnet', t('Magnet: points stick to the open, high, low and close of candles'), this.draw.magnetOn) +
      button('data-act="keep"', 'pin', t('Keep the tool in hand to draw several in a row'), this.draw.keepOn) +
      button(`data-act="delete"${this.draw.hasSelection ? '' : ' disabled'}`, 'close', t('Delete the selected drawing (Del)')) +
      button(`data-act="clear"${this.draw.count ? '' : ' disabled'}`, 'trash', t('Remove all drawings on this pair'));
  }

  /** Open interest, long/short and funding panes read the exchange's statistics, not the candles. */
  private async loadPositioning() {
    const studies = this.studies;
    if (!studies?.wantsPositioning || !this.symbol) return;
    // a rebuild and a menu change can ask for the same thing in the same moment
    const key = `${this.symbol}:${this.interval}:${this.request}`;
    if (key === this.positioningKey && Date.now() - this.positioningAt < 5_000) return;
    this.positioningKey = key;
    this.positioningAt = Date.now();
    const request = this.request;
    try {
      const data = await positioning(this.symbol, this.interval);
      // the chart may have moved on to another pair or timeframe while this was loading
      if (request === this.request && studies === this.studies) studies.setPositioning(data);
    } catch {
      // the panes stay empty; the next refresh tries again
    }
  }

  private renderTimeframes() {
    this.tfEl.innerHTML = Object.keys(INTERVALS)
      .map((tf) => `<button role="tab" data-tf="${tf}" aria-selected="${tf === this.interval}">${tf}</button>`)
      .join('');
  }

  private async load() {
    const request = ++this.request;
    const symbol = this.symbol;
    // dim the old chart right away: the previous pair must not pass for the new one
    this.el.classList.add('loading');
    let data: CandleDto[];
    try {
      data = await candles(symbol, this.interval, HISTORY);
    } catch (error) {
      if (request === this.request) this.showError(t('Could not load {tf} candles: {error}', { tf: this.interval, error: (error as Error).message }));
      return;
    }
    if (request !== this.request) return; // the user already switched to another pair or timeframe
    this.build(data);
    this.el.classList.remove('loading');
  }

  private build(data: CandleDto[]) {
    this.studies?.dispose();
    this.studies = null;
    this.chart?.remove();
    this.el.innerHTML = '';
    const up = css('--up');
    const down = css('--down');
    const ink3 = css('--ink-3');
    const rule = css('--rule');

    this.chart = createChart(this.el, {
      autoSize: true,
      layout: {
        background: { color: css('--bg-1') },
        textColor: ink3,
        fontFamily: CHART_FONT,
        fontSize: 11,
        attributionLogo: false, // credited in the status bar
      },
      grid: { vertLines: { visible: false }, horzLines: { color: css('--rule-soft') } },
      rightPriceScale: { borderVisible: false },
      timeScale: { borderVisible: false, timeVisible: true, secondsVisible: false, rightOffset: 4 },
      crosshair: {
        vertLine: { color: ink3, labelBackgroundColor: rule },
        horzLine: { color: ink3, labelBackgroundColor: rule },
      },
    });

    const reference = data.at(-1)?.close ?? 1;
    const digits = priceDigits(reference);
    this.candles = this.chart.addSeries(CandlestickSeries, {
      upColor: up,
      downColor: down,
      wickUpColor: up,
      wickDownColor: down,
      borderVisible: false,
      priceLineColor: ink3,
      priceLineStyle: LineStyle.Dotted,
      // minMove has to be a power of ten or the library throws "unexpected base"
      priceFormat: { type: 'custom', formatter: (v: number) => px(v), minMove: 10 ** -digits },
    });
    const bars: Bar[] = data.map((c) => ({ time: c.time as UTCTimestamp, open: c.open, high: c.high, low: c.low, close: c.close }));
    this.candles.setData(bars);
    this.lastBar = bars.at(-1) ?? null;

    const volume = this.chart.addSeries(HistogramSeries, {
      priceScaleId: 'volume',
      priceFormat: { type: 'volume' },
      lastValueVisible: false,
      priceLineVisible: false,
    });
    volume.priceScale().applyOptions({ scaleMargins: { top: 0.82, bottom: 0 } });
    volume.setData(
      data.map((c) => ({
        time: c.time as UTCTimestamp,
        value: c.volume,
        color: c.close >= c.open ? 'rgba(46,189,133,.28)' : 'rgba(246,70,93,.28)',
      })),
    );

    this.history = data.map((c) => ({ ...c }));
    this.times = data.map((c) => c.time);
    this.draw.attach(this.chart, this.candles, () => this.times, INTERVALS[this.interval], () => this.history);
    this.studies = new Studies(this.chart, this.candles, (lines) => this.onBacktest(lines));
    this.studies.setScaleOut(load('planScale', false));
    this.studies.setEnabled(this.menu.enabled);
    this.studies.setBars(this.history);
    void this.loadPositioning();

    this.markerList = [];
    this.markers = createSeriesMarkers(this.candles, []);
    this.wallLines.clear();
    this.syncWalls();
    this.alertLines.clear();
    this.syncAlerts();
    // Alt + click: an alert at the price under the cursor
    this.clicked = null;
    this.chart.subscribeClick((param) => {
      const event = param.sourceEvent;
      if (!event?.altKey && param.time !== undefined) this.clicked = param.time as number;
      if (!event?.altKey || !param.point || !this.candles) return;
      const price = this.candles.coordinateToPrice(param.point.y);
      if (price !== null && price > 0) this.alerts.add(this.symbol, price);
    });
    this.addLiquidationMarkers(this.market.liquidations.filter((l) => l.symbol === this.symbol));
    this.addSignalMarkers(this.market.signals.filter((s) => s.symbol === this.symbol));
    this.chart.timeScale().setVisibleLogicalRange({ from: Math.max(0, bars.length - 110), to: bars.length + 3 });
    this.applyMoment();
  }

  /** Opens on a shared moment: kept until the chart has its candles, then centred and marked. */
  focusMoment(at: number) {
    this.moment = at;
    this.applyMoment();
  }

  private applyMoment() {
    if (this.moment === null || !this.chart || !this.markers || !this.times.length) return;
    const step = INTERVALS[this.interval];
    const time = Math.floor(this.moment / step) * step;
    const index = this.times.findIndex((t) => t >= time);
    // older than the history on screen: nothing to point at, the chart opens as usual
    if (index < 0 || this.times[0] > time) {
      this.moment = null;
      return;
    }
    this.markerList.push({ time: time as UTCTimestamp, position: 'aboveBar', color: css('--ink'), shape: 'arrowDown', size: 1.2, text: t('shared moment') });
    this.markerList.sort((a, b) => (a.time as number) - (b.time as number));
    this.markers.setMarkers(this.markerList);
    this.chart.timeScale().setVisibleLogicalRange({ from: index - 70, to: index + 40 });
    // the candle shown, for tests and anyone reading the page
    this.el.dataset.moment = String(time);
    this.moment = null;
  }

  /**
   * The moment a share link points at: the candle clicked last, else the latest signal on this pair
   * the chart can show, else now.
   */
  shareMoment(): number | null {
    if (this.clicked !== null) return this.clicked;
    const first = this.times[0];
    const signal = this.market.signals.find((s) => s.symbol === this.symbol && first !== undefined && s.time / 1000 >= first);
    return signal ? Math.floor(signal.time / 1000) : null;
  }

  private tick(price: number) {
    if (!this.candles || !this.lastBar) return;
    this.lastBar = liveBar(this.lastBar, price, INTERVALS[this.interval], Math.floor(Date.now() / 1000));
    this.candles.update(this.lastBar);

    const last = this.history.at(-1);
    if (last && last.time === this.lastBar.time) Object.assign(last, this.lastBar);
    else {
      this.history.push({ ...this.lastBar, volume: 0 });
      this.times.push(this.lastBar.time);
    }
    this.studies?.live(this.history);
  }

  /** Walls of this pair as dashed price lines, updated in place so they do not flicker. */
  private syncWalls() {
    if (!this.candles) return;
    const wanted = new Map(this.market.wallsFor(this.symbol).map((w) => [`${w.side}:${w.price}`, w]));
    for (const [key, line] of this.wallLines) {
      if (!wanted.has(key)) {
        this.candles.removePriceLine(line);
        this.wallLines.delete(key);
      }
    }
    for (const [key, wall] of wanted) {
      const existing = this.wallLines.get(key);
      if (existing) {
        existing.applyOptions({ title: usd(wall.size) });
        continue;
      }
      this.wallLines.set(
        key,
        this.candles.createPriceLine({
          price: wall.price,
          color: css(wall.side === 'BID' ? '--up' : '--down'),
          lineWidth: 1,
          lineStyle: LineStyle.Dashed,
          axisLabelVisible: true,
          title: usd(wall.size),
        }),
      );
    }
  }

  /** This pair's price alerts as solid amber lines, so they read differently from walls. */
  private syncAlerts() {
    if (!this.candles) return;
    const wanted = new Map(this.alerts.for(this.symbol).map((a) => [a.id, a]));
    for (const [id, line] of this.alertLines) {
      if (!wanted.has(id)) {
        this.candles.removePriceLine(line);
        this.alertLines.delete(id);
      }
    }
    for (const [id, alert] of wanted) {
      if (this.alertLines.has(id)) continue;
      this.alertLines.set(
        id,
        this.candles.createPriceLine({
          price: alert.level,
          color: css('--ind-amber'),
          lineWidth: 1,
          lineStyle: LineStyle.Solid,
          axisLabelVisible: true,
          title: t('alert'),
        }),
      );
    }
  }

  private addLiquidationMarkers(items: Liquidation[]) {
    if (!this.markers || !this.lastBar) return;
    const step = INTERVALS[this.interval];
    for (const l of items) {
      if (l.price * l.quantity < MIN_MARKER_USD) continue;
      const time = (Math.floor(l.time / 1000 / step) * step) as UTCTimestamp;
      this.markerList.push(
        l.side === 'LONG'
          ? { time, position: 'belowBar', color: css('--down'), shape: 'circle', size: 0.6 }
          : { time, position: 'aboveBar', color: css('--up'), shape: 'circle', size: 0.6 },
      );
    }
    this.markerList.sort((a, b) => (a.time as number) - (b.time as number));
    this.markers.setMarkers(this.markerList);
  }

  /** Where the detector fired on this pair, in the accent colour so they stand apart from liquidations. */
  private addSignalMarkers(signals: Signal[]) {
    if (!this.markers || !this.lastBar) return;
    const step = INTERVALS[this.interval];
    const accent = css('--accent');
    for (const s of signals) {
      const time = (Math.floor(s.time / 1000 / step) * step) as UTCTimestamp;
      this.markerList.push(
        s.type === 'PUMP'
          ? { time, position: 'belowBar', color: accent, shape: 'arrowUp', size: 0.8 }
          : s.type === 'DUMP'
            ? { time, position: 'aboveBar', color: accent, shape: 'arrowDown', size: 0.8 }
            : { time, position: 'aboveBar', color: accent, shape: 'square', size: 0.5 },
      );
    }
    this.markerList.sort((a, b) => (a.time as number) - (b.time as number));
    this.markers.setMarkers(this.markerList);
  }

  private showError(message: string) {
    this.el.classList.remove('loading');
    this.studies?.dispose();
    this.studies = null;
    renderBacktest(this.backtestEl, []);
    this.draw.detach();
    this.chart?.remove();
    this.chart = null;
    this.candles = null;
    this.el.innerHTML = `<p class="empty-note">${message}</p>`;
  }
}
