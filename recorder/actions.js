'use strict';
// 画面の操作 (クリックと入力) を記録して、同じ順に画面で再現する。通信の記録 (HAR) とは別に持つ。
const {banner, mark} = require('./replay');
const sleep = ms => new Promise(r => setTimeout(r, ms));
const MAX_ACTIONS = 500;

/* ページの中で動く。人の操作だけを拾う。パスワードの値は持ち出さない */
function watch() {
  const quote = value => JSON.stringify(String(value));
  const only = selector => { try { return document.querySelectorAll(selector).length === 1; } catch { return false; } };
  const path = element => {
    const parts = [];
    for (let e = element; e && e !== document.documentElement; e = e.parentElement) {
      if (e.id && only('#' + CSS.escape(e.id))) { parts.unshift('#' + CSS.escape(e.id)); break; }
      let part = e.tagName.toLowerCase(), n = 1;
      for (let s = e.previousElementSibling; s; s = s.previousElementSibling) if (s.tagName === e.tagName) n++;
      parts.unshift(`${part}:nth-of-type(${n})`);
    }
    return parts.join(' > ');
  };
  const selector = element => {
    const tag = element.tagName.toLowerCase();
    if (element.id && only('#' + CSS.escape(element.id))) return '#' + CSS.escape(element.id);
    const name = element.getAttribute('name');
    if (name) {
      const value = element.type === 'radio' || element.type === 'checkbox' ? `[value=${quote(element.value)}]` : '';
      const found = `${tag}[name=${quote(name)}]${value}`;
      if (only(found)) return found;
    }
    for (const a of element.attributes) {
      if (a.name.startsWith('data-') && only(`${tag}[${a.name}=${quote(a.value)}]`)) return `${tag}[${a.name}=${quote(a.value)}]`;
    }
    return path(element);
  };
  const send = (type, element, extra = {}) => window.gangiAction({type, selector: selector(element),
    tag: element.tagName.toLowerCase(), name: element.getAttribute('name') || element.id || '', url: location.href, ...extra});
  const typed = e => e.matches('textarea, input:not([type=checkbox]):not([type=radio]):not([type=submit]):not([type=button]):not([type=reset]):not([type=image]):not([type=file])');

  document.addEventListener('click', event => {
    if (!event.isTrusted) return;
    const e = event.target.closest('button, a, summary, label, [role=button], input[type=submit], input[type=button]') || event.target;
    // 欄を選んだだけのクリックと、値の変化で分かるものは記録しない
    if (e.matches('input:not([type=submit]):not([type=button]), select, textarea, option') || (e.tagName === 'LABEL' && e.control)) return;
    // Enter で送ると、ブラウザが送信ボタンのクリックを作る。Enter の方を記録済み
    if (event.detail === 0) return;
    send('click', e, {// 要素の文字は、再現するときの照合と同じ取り方 (textContent) にする
    text: (e.textContent || e.value || '').replace(/\s+/g, ' ').trim().slice(0, 60)});
  }, true);
  document.addEventListener('change', event => {
    const e = event.target;
    if (!event.isTrusted) return;
    if (e.tagName === 'SELECT') send('select', e, {value: e.value});
    else if (e.type === 'checkbox' || e.type === 'radio') send('check', e, {checked: e.checked});
    else if (typed(e)) send('fill', e, e.type === 'password' ? {secret: true} : {value: e.value});
  }, true);
  document.addEventListener('keydown', event => {
    const e = event.target;
    if (!event.isTrusted || event.key !== 'Enter' || event.isComposing || !e.matches('input') || !typed(e)) return;
    send('fill', e, e.type === 'password' ? {secret: true} : {value: e.value});
    send('enter', e);
  }, true);
}

async function record(context, list) {
  await context.exposeBinding('gangiAction', (source, action) => {
    // Enter で送った欄は、その後の change でも同じ入力が届く
    const repeated = action.type === 'fill' && list.slice(-2).some(a => a.type === 'fill' && a.selector === action.selector && a.value === action.value);
    if (!repeated && list.length < MAX_ACTIONS) list.push(action);
  });
  await context.addInitScript(watch);
}

const verbs = {click: 'クリック', fill: '入力', select: '選択', check: 'チェック', enter: 'Enter'};
const label = (a, i) => `${i + 1} ${verbs[a.type]}：${(a.text || a.name || a.selector).replace(/\s+/g, ' ').slice(0, 30)}`;

async function find(page, action) {
  const target = page.locator(action.selector);
  // 場所でしか指せない要素は、並びが変わることがあるので、同じ文字のものを先に探す。中の数字などが変わっていれば場所で探す
  if (action.type === 'click' && action.text && action.selector.includes(':nth-of-type(')) {
    const byText = page.locator(action.tag).filter({hasText: action.text, visible: true});
    const same = target.filter({hasText: action.text});
    if (await same.or(byText).first().waitFor({state: 'visible', timeout: 8000}).then(() => true, () => false)) {
      return await same.count() ? same.first() : byText.first();
    }
  }
  const first = target.first();
  await first.waitFor({state: 'attached', timeout: 15000});
  return first;
}

async function perform(page, action, quiet) {
  // 記録では、アドレス欄に入れて移った場合がある。操作で移るのを少し待ち、違えば開く
  if (action.url) {
    const want = new URL(action.url);
    const there = () => new URL(page.url()).pathname === want.pathname;
    if (!there()) await page.waitForURL(u => u.pathname === want.pathname, {timeout: 5000}).catch(() => {});
    if (!there()) await page.goto(want.href);
  }
  const target = await find(page, action);
  if (!quiet) await mark(target, action.type === 'click' || action.type === 'check');
  if (!quiet) await sleep(500);
  if (action.type === 'click') await target.click({timeout: 15000});
  else if (action.type === 'fill') await target.fill(action.value ?? '');
  else if (action.type === 'select') await target.selectOption(action.value);
  else if (action.type === 'check') await target.setChecked(!!action.checked, {force: true});
  else await target.press('Enter');
}

/* 操作で送られた通信は、プレビューの結果として持つ。画面の部品は除く */
function watchResponses(page, results) {
  page.on('response', async response => {
    const request = response.request();
    if (!['document', 'xhr', 'fetch', 'eventsource'].includes(request.resourceType()) || results.length >= 200) return;
    const url = new URL(request.url());
    const type = response.headers()['content-type'] || '';
    const detail = {name: `${request.method()} ${url.pathname}`, method: request.method(), url: url.href,
      headers: request.headers(), body: request.postData(), status: response.status(), ms: -1,
      ok: response.status() < 400, html: type.includes('html'), response: ''};
    results.push(detail);
    if (type.startsWith('text/event-stream')) return;
    detail.response = (await response.text().catch(() => '')).slice(0, 500001);
    detail.ms = request.timing().responseEnd;
  });
}

/* progress は呼び出し元が状態として返す */
async function replayActions(page, url, actions, progress, results) {
  watchResponses(page, results);
  page.on('dialog', dialog => dialog.accept().catch(() => {}));
  await sleep(2500);
  await page.goto(url);
  for (let i = 0; i < actions.length; i++) {
    const action = actions[i], row = progress.steps[i];
    row.state = '実行中';
    await banner(page, `${i + 1}/${actions.length}　${label(action, i)}`);
    try {
      await perform(page, action);
      await sleep(1200);
      row.state = '成功';
    } catch (e) {
      row.state = '失敗';
      row.error = String(e.message || e).split('\n')[0];
      await banner(page, `${label(action, i)}　✕ ${row.error}`);
      break;
    }
  }
  await sleep(3000);
  progress.done = true;
}

module.exports = {record, replayActions, label};
