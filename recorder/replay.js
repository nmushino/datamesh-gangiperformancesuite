'use strict';
// シナリオを画面のあるブラウザで順に動かす。見るための実行で、負荷はかけない。
const sleep = ms => new Promise(r => setTimeout(r, ms));
const crypto = require('node:crypto');

const fill = (text, vars) => text == null ? text : text.replace(/\$\{([A-Za-z0-9_.\-]+)}/g, (all, name) => {
  if (name === 'uuid') return crypto.randomUUID();
  if (!(name in vars)) throw new Error('値がありません: ' + all);
  return vars[name];
});
// URL とフォームの値はエンコードする
const encodedVars = vars => Object.fromEntries(Object.entries(vars).map(([k, v]) => [k, encodeURIComponent(v)]));

/* 画面の下に、今していることを出す。対象ページの CSP に影響されないように、style は要素へ直接設定する */
async function banner(page, title, detail = '') {
  await page.evaluate(([title, detail]) => {
    let box = document.getElementById('gangi-banner');
    if (!box) {
      box = document.createElement('div');
      box.id = 'gangi-banner';
      Object.assign(box.style, {position: 'fixed', left: '0', right: '0', bottom: '0', zIndex: '2147483647',
        background: '#16212c', color: '#fff', font: '16px/1.5 sans-serif', padding: '10px 16px',
        // 下にあるボタンを押せるように、クリックは通す
        pointerEvents: 'none', maxHeight: '45vh', overflow: 'hidden', whiteSpace: 'pre-wrap', wordBreak: 'break-all'});
      document.documentElement.append(box);
    }
    box.textContent = detail ? title + '\n' + detail : title;
  }, [title, detail]).catch(() => {});
}

/* 操作する場所を赤い枠で囲む。click なら、押す位置に丸も出す。画面の操作の邪魔はしない */
async function mark(target, click = false) {
  await target.scrollIntoViewIfNeeded().catch(() => {});
  await target.evaluate((element, click) => {
    document.querySelectorAll('[data-gangi-mark]').forEach(e => e.remove());
    const r = element.getBoundingClientRect();
    const add = style => {
      const box = document.createElement('div');
      box.dataset.gangiMark = '';
      Object.assign(box.style, {position: 'fixed', boxSizing: 'border-box', pointerEvents: 'none', zIndex: '2147483646', ...style});
      document.documentElement.append(box);
    };
    add({left: r.left - 6 + 'px', top: r.top - 6 + 'px', width: r.width + 12 + 'px', height: r.height + 12 + 'px',
      border: '4px solid #e11d48', borderRadius: '8px', boxShadow: '0 0 0 5px rgba(225,29,72,.25)'});
    if (click) {
      add({left: r.left + r.width / 2 - 14 + 'px', top: r.top + r.height / 2 - 14 + 'px', width: '28px', height: '28px',
        border: '3px solid #e11d48', borderRadius: '50%', background: 'rgba(225,29,72,.35)'});
    }
  }, click).catch(() => {});
}

/* 開いているページに同じ行き先のリンクがあれば、押す場所として示す。通信は、記録どおりに開いて送る */
async function markLink(page, url) {
  const links = page.locator('a[href]');
  const index = await links.evaluateAll((list, href) => list.findIndex(a => a.href === href && a.getClientRects().length), url.href)
    .catch(() => -1);
  if (index < 0) return;
  await mark(links.nth(index), true);
  await sleep(1000);
}

/* 開いているページに送り先の合うフォームがあれば、人の操作と同じように入力して送信する */
async function submitForm(page, url, body, quiet) {
  // 測定では、見せるための枠も間も入れない
  const pause = ms => quiet ? null : sleep(ms);
  const forms = page.locator('form');
  for (let i = 0; i < await forms.count(); i++) {
    const form = forms.nth(i);
    const target = await form.evaluate(f => ({action: f.action, method: f.method}));
    if (target.method !== 'post' || new URL(target.action).pathname !== url.pathname) continue;
    for (const [name, value] of new URLSearchParams(body)) {
      const field = form.locator(`[name=${JSON.stringify(name)}]`).first();
      if (!await field.count()) continue;
      const kind = await field.evaluate(e => e.tagName === 'SELECT' ? 'select' : e.type);
      // 隠し項目は、ページが持っている値をそのまま使う
      if (kind === 'hidden') continue;
      // 選ぶ欄は押す操作、文字の欄は枠だけ
      if (!quiet) await mark(field, kind === 'select' || kind === 'checkbox' || kind === 'radio');
      if (kind === 'select') await field.selectOption(value);
      else if (kind === 'checkbox' || kind === 'radio') await form.locator(`[name=${JSON.stringify(name)}][value=${JSON.stringify(value)}]`).check();
      else if (quiet) await field.fill(value);
      else { await field.fill(''); await field.pressSequentially(value, {delay: 80}); }
      await pause(400);
    }
    const button = form.locator('button:not([type=button]):not([type=reset]), input[type=submit]').first();
    if (!quiet) await mark(button, true);
    await pause(1000);
    const [response] = await Promise.all([page.waitForNavigation(), button.click()]);
    return response;
  }
  return null;
}

/* リダイレクトがあれば最初の応答を判定に使う（負荷試験はリダイレクトを追わないため） */
async function firstResponse(response) {
  let request = response.request();
  while (request.redirectedFrom()) request = request.redirectedFrom();
  return await request.response() || response;
}

// 取り出し式は負荷をかける側 (Java) の書き方なので、先頭の (?i) などと \Q…\E の引用を JavaScript 用に直す
const jsRegex = expr => {
  const [, flags = '', body] = /^(?:\(\?([ims]+)\))?([\s\S]*)$/.exec(expr);
  return new RegExp(body.replace(/\\Q([\s\S]*?)(\\E|$)/g, (all, text) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')), flags);
};

// $.a.b[0] や ['a'] の書き方は、点区切り a.b.0 にする（ScenarioClient.dotted と同じ）
const dotted = expr => expr.trim().replace(/^\$/, '').replace(/\[\s*['"]([^'"\]]+)['"]\s*\]/g, '.$1')
  .replace(/\[\s*(\d+)\s*\]/g, '.$1').replace(/^\./, '');

function extract(step, body, headers, vars) {
  for (const e of step.extracts || []) {
    let value = null;
    if (e.type === 'header') {
      // 「ヘッダー名 正規表現」なら、値の一部を取り出す
      const [, name, pattern] = /^(\S+)(?:\s+([\s\S]+))?$/.exec(e.expr.trim());
      value = headers[name.toLowerCase()];
      if (value != null && pattern) value = jsRegex(pattern).exec(value)?.[1];
    }
    else if (e.type === 'json') {
      try { value = dotted(e.expr).split('.').reduce((node, key) => node?.[key], JSON.parse(body)); } catch { value = null; }
    } else value = jsRegex(e.expr).exec(body)?.[1];
    if (value == null) throw new Error('値を取り出せません: ' + e.name);
    vars[e.name] = String(value);
  }
}

async function runStep(page, step, vars, quiet = false) {
  // URL 全体が取り出した値のときは、そのまま使う
  const whole = /^\$\{([^}]+)\}$/.exec(step.url);
  const url = whole && vars[whole[1]] ? new URL(vars[whole[1]].replace(/&amp;/g, '&'), step.base)
    : new URL(fill(step.url, encodedVars(vars)), step.base);
  const headers = Object.fromEntries(Object.entries(step.headers || {}).map(([k, v]) => [k, fill(v, vars)]));
  const type = Object.entries(headers).find(([k]) => k.toLowerCase() === 'content-type')?.[1] || '';
  const form = type.includes('x-www-form-urlencoded');
  const body = fill(step.body, form ? encodedVars(vars) : vars);
  // ブラウザはリダイレクトを自動で追う。追った先は、次のステップでもう一度開かない（認可コードは1回しか使えない）
  if (!page.seen) {
    page.seen = new Map();
    page.on('response', r => {
      if (r.request().isNavigationRequest() && r.frame() === page.mainFrame()) page.seen.set(r.url(), r);
    });
  }
  const followed = step.method === 'GET' && page.seen.get(url.href);
  if (followed) {
    page.seen.delete(url.href);
    const last = await followed.allHeaders();
    return {page: false, status: followed.status(), body: await followed.text().catch(() => ''), headers: last,
      html: (last['content-type'] || '').includes('html'), ms: followed.request().timing().responseEnd,
      sent: {url: url.href, headers: await followed.request().allHeaders(), body: null}};
  }
  page.seen.clear();
  let response = null;
  // Server-Sent Events には画面が無い。URL は開かずに、直前の画面を表示したままページ内から受け取る
  const events = Object.entries(headers).some(([k, v]) => k.toLowerCase() === 'accept' && v.includes('text/event-stream'));
  if (!events && step.method === 'GET' && Object.keys(headers).every(k => /^(accept|accept-language|referer|user-agent)$/i.test(k))) {
    if (!quiet) await markLink(page, url);
    const started = Date.now();
    // 終わりの無い Server-Sent Events は読み込みが完了しないので、応答が始まった時点で種類を見る
    response = await page.goto(url.href, {waitUntil: 'commit'});
    if ((response.headers()['content-type'] || '').startsWith('text/event-stream')) {
      const ms = Date.now() - started;
      await sleep(quiet ? 0 : 1500);
      const first = await firstResponse(response), request = first.request();
      return {page: false, status: first.status(), headers: await first.allHeaders(), html: false, ms,
        body: await page.evaluate(() => document.body?.innerText || '').catch(() => ''),
        sent: {url: request.url(), headers: await request.allHeaders(), body: null}};
    }
    await page.waitForLoadState('load');
  } else if (step.method === 'POST' && form) {
    response = await submitForm(page, url, body || '', quiet);
  }
  if (response) {
    const first = await firstResponse(response), request = first.request();
    const last = await response.allHeaders();
    return {page: true, status: first.status(), body: await response.text().catch(() => ''), headers: await first.allHeaders(),
      html: (last['content-type'] || '').includes('html'), ms: request.timing().responseEnd,
      sent: {url: request.url(), headers: await request.allHeaders(), body: request.postData()}};
  }
  // 画面に対応する操作が無い通信は、ページ内から送って内容を表示する
  if (!page.url().startsWith(url.origin)) await page.goto(url.origin);
  const result = await page.evaluate(async ([url, method, headers, body, listen]) => {
    const started = performance.now();
    const abort = new AbortController();
    const r = await fetch(url, {method, headers, body: body || undefined, signal: abort.signal});
    const answered = performance.now() - started;
    let text = '';
    const stream = (r.headers.get('content-type') || '').startsWith('text/event-stream');
    if (stream) {
      // listen の間に届いた分を読んで閉じる (0 なら最初に届いた分だけ)
      const reader = r.body.getReader(), decoder = new TextDecoder(), until = Date.now() + (listen || 10000);
      while (Date.now() < until) {
        const chunk = await Promise.race([reader.read(), new Promise(done => setTimeout(done, until - Date.now(), {}))]);
        if (!chunk.value) break;
        text += decoder.decode(chunk.value, {stream: true});
        if (!listen) break;
      }
      abort.abort();
    } else text = await r.text();
    return {status: r.status, body: text, headers: Object.fromEntries(r.headers), ms: stream ? answered : performance.now() - started,
      html: (r.headers.get('content-type') || '').includes('html')};
  }, [url.href, step.method, headers, body, quiet ? 0 : 3000]);
  if (!quiet) await banner(page, `${step.method} ${url.pathname} → HTTP ${result.status}`, result.body.slice(0, 600));
  return {...result, sent: {url: url.href, headers, body}};
}

/* 応答を判定して、次のステップで使う値を取り出す */
function judge(step, result, vars) {
  const expected = (step.expectStatus || '').split(',').map(s => s.trim()).filter(Boolean);
  if (expected.length ? !expected.includes(String(result.status)) : result.status >= 400) throw new Error('HTTP ' + result.status + (expected.length ? `（期待は ${expected.join(',')}）` : ''));
  if (step.expectText && !result.body.includes(step.expectText)) throw new Error(`応答に「${step.expectText}」がありません`);
  extract(step, result.body, result.headers, vars);
}

/* progress は呼び出し元が状態として返す。閉じられたら例外で抜ける */
async function replay(page, steps, progress, results) {
  await sleep(2500);
  const vars = {};
  for (let i = 0; i < steps.length; i++) {
    const step = steps[i], row = progress.steps[i];
    row.state = '実行中';
    await banner(page, `${i + 1}/${steps.length}　${step.name}`);
    await sleep(800);
    // プレビュー画面に返す内容。状態の問い合わせは何度も来るので、大きいものは別に持つ
    const detail = {name: step.name, method: step.method, url: step.url, headers: {}, body: step.body};
    results.push(detail);
    try {
      const result = await runStep(page, step, vars);
      row.status = result.status;
      Object.assign(detail, result.sent, {status: result.status, ms: result.ms, html: result.html,
        response: result.body.slice(0, 500001)});
      judge(step, result, vars);
      row.state = '成功';
      detail.ok = true;
      await banner(page, `${i + 1}/${steps.length}　${step.name}　✓ 成功（HTTP ${result.status}）`);
    } catch (e) {
      row.state = '失敗';
      row.error = String(e.message || e).split('\n')[0];
      Object.assign(detail, {ok: false, error: row.error});
      await banner(page, `${i + 1}/${steps.length}　${step.name}　✕ ${row.error}`);
      break;
    }
    await sleep(2000);
  }
  progress.done = true;
}

module.exports = {replay, runStep, judge, banner, mark};
