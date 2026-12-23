const menu = document.querySelector('.menu');
const topics = document.querySelector('#topics');
const narrow = matchMedia('(max-width: 50rem)');

function setMenu(expanded) {
  menu.hidden = !narrow.matches;
  topics.hidden = narrow.matches && !expanded;
  menu.setAttribute('aria-expanded', String(!topics.hidden));
}

setMenu(false);
narrow.addEventListener('change', () => setMenu(false));
menu.addEventListener('click', () => setMenu(topics.hidden));
topics.addEventListener('click', event => {
  if (event.target.closest('a')) setMenu(false);
});
topics.addEventListener('keydown', event => {
  if (event.key === 'Escape' && narrow.matches) {
    setMenu(false);
    menu.focus();
  }
});

if (navigator.clipboard) {
  for (const pre of document.querySelectorAll('pre[aria-label]')) {
    const box = document.createElement('div');
    box.className = 'example';
    const bar = document.createElement('div');
    bar.className = 'caption';
    const label = pre.getAttribute('aria-label');
    bar.textContent = label;
    const copy = document.createElement('button');
    copy.type = 'button';
    copy.textContent = 'Copy';
    copy.setAttribute('aria-label', 'Copy ' + label);
    const status = document.createElement('span');
    status.className = 'sr';
    status.setAttribute('role', 'status');
    let reset;
    copy.addEventListener('click', async () => {
      clearTimeout(reset);
      try {
        await navigator.clipboard.writeText(pre.innerText);
        copy.textContent = 'Copied';
        status.textContent = label + ' copied';
      } catch {
        const range = document.createRange();
        range.selectNodeContents(pre);
        const selection = window.getSelection();
        selection.removeAllRanges();
        selection.addRange(range);
        copy.textContent = 'Selected';
        status.textContent = 'Copy the selected text using your device controls';
      }
      reset = setTimeout(() => {
        copy.textContent = 'Copy';
        status.textContent = '';
      }, 2400);
    });
    pre.before(box);
    bar.append(copy, status);
    box.append(bar, pre);
  }
}
