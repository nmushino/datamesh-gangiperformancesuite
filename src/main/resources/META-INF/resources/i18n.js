'use strict';
/* 日本語の画面を、選んだ言語で表示する。文言は i18n-en.js（日本語 → 英語）にあり、{} は差し込まれる値 */
(() => {
  const KEY = 'gangi.lang';
  const JA = /[ぁ-んァ-ヶ一-龠々✓✕（）。、：]/;
  let lang = localStorage.getItem(KEY) === 'en' ? 'en' : 'ja';
  let exact, patterns;

  function build() {
    exact = new Map(); patterns = [];
    for (const [ja, en] of window.GANGI_EN || []) {
      if (!ja.includes('{}')) { exact.set(ja, en); continue; }
      const parts = ja.split('{}').map(p => p.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
      patterns.push({re: new RegExp('^' + parts.join('([\\s\\S]*?)') + '$'), en, weight: ja.replace(/\{\}/g, '').length, head: ja.split('{}')[0]});
    }
    // 固定の文字が多い文から当てる
    patterns.sort((a, b) => b.weight - a.weight);
  }

  function lookup(text, depth) {
    if (exact.has(text)) return exact.get(text);
    for (const p of patterns) {
      if (!text.startsWith(p.head)) continue;
      const m = text.match(p.re);
      if (!m) continue;
      // {1} {2} は順番を入れ替えるとき。{} は出てきた順
      let n = 0;
      return p.en.replace(/\{(\d?)\}/g, (all, i) => translate(m[i ? Number(i) : ++n] ?? '', depth + 1)).replace(/ {2,}/g, ' ').replace(/ ;/g, ';');
    }
    return null;
  }

  // 数値と単位だけの表示
  const UNITS = {'件/秒': ' req/s', '秒': ' s', '回': ' times', '台': '', '件': '', '人以上': ' users or more', '人': ' users', '分': ' min', '時間': ' h', '日': ' days', '以内': ' or less'};
  const AMOUNT = /^([\d,.:–〜-]+) ?(件\/秒|人以上|時間|以内|秒|回|台|件|人|分|日)$/;

  /* 1つの文で見つからなければ、文や区切りごとに訳す */
  function translate(text, depth = 0) {
    if (!JA.test(text) || depth > 4) return text;
    const [, head, core, tail] = text.match(/^(\s*)([\s\S]*?)(\s*)$/);
    const key = core.replace(/\s+/g, ' ');
    // 「ただし」は、後ろの原因の文とは分けて訳す
    if (key.startsWith('ただし ')) return head + 'However: ' + translate(key.slice(4), depth + 1) + tail;
    const amount = key.match(AMOUNT);
    // 原因が「、」で並ぶ文は、先に1件ずつに分ける（1つの型が全体に当たらないように）
    let found = amount ? amount[1] + UNITS[amount[2]]
      : /）、/.test(key) && !exact.has(key) && !/。./.test(key) ? key.replace(/。$/, '').split(/(?<=）)、/).map(p => translate(p, depth + 1)).join(', ') + (key.endsWith('。') ? '.' : '')
      : lookup(key, depth);
    if (found == null) {
      for (const [split, join] of [[/(?<=。)/, ' '], [/、/, ', '], [/ (?=[・／])|　/, ' ']]) {
        const parts = key.split(split).filter(Boolean);
        if (parts.length < 2) continue;
        const next = parts.map(p => translate(p, depth + 1));
        if (next.some((v, i) => v !== parts[i])) { found = next.join(join); break; }
      }
    }
    if (found == null) return text;
    return head + found + tail;
  }

  // 入力欄の中身、送受信した内容は訳さない
  const SKIP = 'textarea,code,pre,script,style,[data-raw]';
  const ATTRS = ['title', 'placeholder', 'aria-label', 'alt'];
  const original = new WeakMap();   // node → {属性名か 'text': [日本語, 表示中の値]}

  function set(node, name, read, write) {
    const value = read();
    let store = original.get(node);
    const before = store?.[name];
    // 画面側が書き換えた値は、新しい日本語として扱う
    const ja = before && before[1] === value ? before[0] : value;
    const next = lang === 'en' ? translate(ja) : ja;
    if (!store) original.set(node, store = {});
    store[name] = [ja, next];
    if (next !== value) write(next);
  }

  function text(node) {
    const parent = node.parentElement;
    if (!parent || parent.closest(SKIP)) return;
    // value の無い option は表示の文字を送るので、訳す前に固定する
    if (parent.tagName === 'OPTION' && !parent.hasAttribute('value')) parent.setAttribute('value', parent.textContent);
    set(node, 'text', () => node.nodeValue, v => node.nodeValue = v);
  }

  function element(el) {
    for (const a of ATTRS) if (el.hasAttribute(a)) set(el, a, () => el.getAttribute(a), v => el.setAttribute(a, v));
  }

  function walk(root) {
    if (root.nodeType === Node.TEXT_NODE) return text(root);
    if (root.nodeType !== Node.ELEMENT_NODE) return;
    element(root);
    const it = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT);
    for (let n = it.nextNode(); n; n = it.nextNode()) n.nodeType === Node.TEXT_NODE ? text(n) : element(n);
  }

  function apply() {
    document.documentElement.lang = lang;
    walk(document.body);
    const title = document.querySelector('title');
    if (title?.firstChild) text(title.firstChild);
    document.querySelectorAll('[data-lang]').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.lang === lang)));
  }

  function start() {
    build();
    new MutationObserver(records => {
      for (const r of records) {
        if (r.type === 'childList') r.addedNodes.forEach(walk);
        else if (r.type === 'characterData') text(r.target);
        else element(r.target);
      }
    }).observe(document.documentElement, {subtree: true, childList: true, characterData: true, attributes: true, attributeFilter: ATTRS});
    document.querySelectorAll('[data-lang]').forEach(b => b.onclick = () => {
      lang = b.dataset.lang;
      localStorage.setItem(KEY, lang);
      apply();
    });
    apply();
  }

  const ask = window.confirm.bind(window);
  window.confirm = message => ask(lang === 'en' ? translate(String(message)) : message);
  // 別のウィンドウで切り替えたら合わせる
  window.addEventListener('storage', e => { if (e.key === KEY) { lang = e.newValue === 'en' ? 'en' : 'ja'; apply(); } });
  window.gangiTranslate = translate;
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start); else start();
})();
