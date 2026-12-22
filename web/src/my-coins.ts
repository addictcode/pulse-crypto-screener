import { load, save } from './storage';
import { sanitizeLists, toggled, type Watchlist } from './watchlists';

// "My coins" of the simple pages is the terminal's own watchlist (the one its stars add to), so a
// coin followed here is starred there and the other way round.

function lists(firstName: string): Watchlist[] {
  // nothing stored: start empty. The terminal's default pair of BTC and ETH is not a choice anyone made
  return sanitizeLists(load<unknown>('watchlists', null), load<unknown>('watchlist', null) ?? [], firstName);
}

const active = (all: Watchlist[]) => all.find((l) => l.id === load('watchActive', '')) ?? all[0];

export const myCoins = (): string[] => active(lists('-')).symbols;

/** Adds the coin or takes it out; returns whether it is on the list now. */
export function toggleMine(symbol: string, listName: string): boolean {
  const before = lists(listName);
  const after = toggled(before, active(before).id, symbol);
  save('watchlists', after);
  return active(after).symbols.includes(symbol);
}
