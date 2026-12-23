import './ask-form.css';

/** Where a question is answered. After "#", so it never reaches the server's logs as an address. */
export function askHref(question: string, symbol: string | null = null): string {
  const about = symbol ? `&c=${encodeURIComponent(symbol)}` : '';
  return `${document.documentElement.dataset.pageLang === 'ru' ? '/ru' : ''}/ask/#q=${encodeURIComponent(question)}${about}`;
}

/** The question field of the feed and of a coin's page: the answer opens on a page of its own. */
export function mountAskForm(symbol: string | null = null) {
  const form = document.getElementById('ask-form') as HTMLFormElement | null;
  form?.addEventListener('submit', (e) => {
    e.preventDefault();
    const input = form.elements.namedItem('q') as HTMLInputElement;
    // an empty field asks what its placeholder suggests
    location.href = askHref(input.value.trim() || input.placeholder.replace(/^[^:?]+: /, ''), symbol);
  });
}
