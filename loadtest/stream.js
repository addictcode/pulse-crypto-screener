// Only the market stream: VUS terminals held open for HOLD seconds, compressed as in a browser.
// WATCH is how many pairs each says it shows (the terminal's screen is about 40); WATCH=0 says
// nothing, as a page from before Market.watch did, and gets every pair at every tick.
//   loadtest/run.sh stream -e VUS=100 -e WATCH=0
import ws from 'k6/ws';
import { Counter, Rate } from 'k6/metrics';
import { address, params } from './common.js';

const BASE = (__ENV.BASE || 'http://web').replace(/^http/, 'ws');
const VUS = Number(__ENV.VUS || 100);
const HOLD = Number(__ENV.HOLD || 45);
const WATCH = Number(__ENV.WATCH || 40);

const messages = new Counter('stream_messages');
const rowBytes = new Counter('stream_row_bytes');
const refused = new Rate('stream_refused');

export const options = {
  scenarios: { terminals: { executor: 'per-vu-iterations', vus: VUS, iterations: 1, maxDuration: `${HOLD + 30}s` } },
  thresholds: { stream_refused: ['rate<0.01'] },
};

export default function () {
  // each at its own place in the list, as people scroll and sort differently
  const from = (__VU * 7) % 480;
  const pairs = Array.from({ length: WATCH }, (_, i) => `FAKE${String(from + i).padStart(3, '0')}USDT`);
  let got = 0;
  ws.connect(`${BASE}/ws/market`, { ...params(address(), 'stream'), compression: 'deflate' }, (socket) => {
    socket.on('open', () => WATCH && socket.send(JSON.stringify({ watch: pairs })));
    socket.on('message', (data) => {
      got++;
      messages.add(1);
      if (data.endsWith('"type":"delta"}')) rowBytes.add(data.length);
    });
    socket.setTimeout(() => socket.close(), HOLD * 1000);
  });
  refused.add(got === 0);
}
