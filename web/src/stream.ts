// The live stream, for the terminal. Apart from market.ts and api.ts so that the landing and the
// simple pages, which only poll, do not download it.
import { STANDALONE, startDemoFeed } from './api';
import type { Market } from './market';
import type { StreamMessage } from './types';

/** How often the page looks whether its pairs on screen are others now (a scroll, another list). */
const WATCH_MS = 500;
/** A tab in the background lets its stream go after this long (see connect). */
const RELEASE_HIDDEN_MS = 60_000;

/**
 * Keeps one WebSocket to the backend alive. The backend sends a fresh snapshot on every
 * connect, so a reconnect needs no catch-up logic on this side.
 *
 * A tab left in the background (a video watched, the terminal forgotten) closes its stream after
 * a minute and opens it again when looked at: the server has a client limit, and a forgotten tab
 * should not take the place of someone watching. `keepInBackground` says when the stream is needed
 * unseen: price alerts fire exactly in a hidden tab, and a recording must not lose its feed.
 */
function connect(market: Market, url: string, keepInBackground: () => boolean = () => false) {
  let attempt = 0;
  let socket: WebSocket | null = null;
  let released = false;
  let releaseTimer: number | undefined;
  /** What this connection was told is on screen; a new one knows nothing yet. */
  let told = '';

  // the server sends these pairs at every tick and the others every few seconds
  const tell = () => {
    if (socket?.readyState !== WebSocket.OPEN) return;
    const symbols = market.watched();
    if (!symbols) return;
    const message = JSON.stringify({ watch: symbols.sort() });
    if (message === told) return;
    told = message;
    socket.send(message);
  };
  setInterval(tell, WATCH_MS);

  const open = () => {
    const ws = new WebSocket(url);
    socket = ws;
    told = '';
    let served = false;
    ws.onopen = () => market.setConnection('live');
    ws.onmessage = (event) => {
      // a full server accepts the socket and closes it before the snapshot: only data counts as a
      // working connection, or every refused visitor would knock again twice a second
      if (!served) {
        served = true;
        attempt = 0;
      }
      market.apply(JSON.parse(event.data) as StreamMessage);
    };
    ws.onclose = (event) => {
      if (socket !== ws) return;
      socket = null;
      market.setConnection('reconnecting');
      if (released) return;
      // 1013, try again later: the server is at its client limit; spread the retries out
      const floor = event.code === 1013 ? 5_000 + Math.random() * 5_000 : 0;
      // after a restart everybody comes back at once; the spread keeps it from being one moment
      const delay = Math.max(floor, Math.min(15_000, 500 * 2 ** attempt++) * (0.7 + Math.random() * 0.6));
      setTimeout(() => {
        if (!released && !socket) open();
      }, delay);
    };
  };

  const releaseLater = () => {
    releaseTimer = window.setTimeout(() => {
      if (!document.hidden) return;
      // still needed unseen: ask again in a minute, so it goes once the alert has fired
      if (keepInBackground()) {
        releaseLater();
        return;
      }
      released = true;
      // let go of it at once: if the tab comes back before the close completes, a new one opens
      const ws = socket;
      socket = null;
      ws?.close(1000, 'tab in the background');
      market.setConnection('reconnecting');
    }, RELEASE_HIDDEN_MS);
  };

  document.addEventListener('visibilitychange', () => {
    clearTimeout(releaseTimer);
    if (document.hidden) {
      releaseLater();
    } else if (released) {
      released = false;
      attempt = 0;
      if (!socket) open();
    }
  });

  open();
}

/**
 * Starts the market feed: the backend's stream, or in the demo the browser's own connection to
 * Binance. Resolves once the feed is running; rejects when the demo cannot reach the exchange.
 */
export async function startFeed(market: Market, keepInBackground?: () => boolean): Promise<void> {
  if (STANDALONE) return startDemoFeed(market);
  const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
  connect(market, `${scheme}://${location.host}/ws/market`, keepInBackground);
}
