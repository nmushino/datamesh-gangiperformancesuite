// 記録用ブラウザの画面を表示し、終了したらシナリオに登録する。
import RFB from './api/record/novnc/core/rfb.js';

const $ = id => document.getElementById(id);
let rfb = null;
let done = false;

async function call(path) {
  const response = await fetch('api/record' + path, {method: 'POST', headers: {'X-Gangi': '1'}});
  const text = await response.text();
  let body = null;
  try { body = text ? JSON.parse(text) : null; } catch { /* 本文が JSON でない */ }
  if (!response.ok) throw new Error(body?.message || body?.details || `失敗しました (${response.status})`);
  return body;
}

async function connect() {
  const {ticket} = await call('/ticket');
  const url = new URL('record/screen?ticket=' + ticket, location.href);
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:';
  rfb = new RFB($('screen'), url.href);
  rfb.scaleViewport = true;
  // 文字がにじまないように、画質を最高にする (通信は手元か同じ Pod なので軽い)
  rfb.qualityLevel = 9;
  // キー入力は画面の映像ではなく #ime が受ける。手元の日本語入力を使うため
  rfb.focusOnClick = false;
  rfb.addEventListener('connect', () => {
    $('state').textContent = '記録中：下の画面を操作してください（日本語もそのまま入力できます。最長15分）';
    ime.focus({preventScroll: true});
  });
  rfb.addEventListener('disconnect', () => { if (!done) $('state').textContent = '画面の接続が切れました。再読み込みしてください'; });
}

const ime = $('ime');
let composing = false;

function sendText(text) {
  if (!rfb) return;
  for (const c of text) {
    const code = c.codePointAt(0);
    rfb.sendKey(c === '\n' ? 0xff0d : c === '\t' ? 0xff09 : code < 0x100 ? code : 0x01000000 + code, null);
  }
}

// Shift などは、押している間だけ記録用ブラウザでも押したままにする（Shift+クリックなど）。
// 記録用ブラウザは Linux なので、Mac の Command は Control にする
const MODIFIERS = {Shift: 0xffe1, Control: 0xffe3, Meta: 0xffe3, Alt: 0xffe9};
const held = new Set();
function release() {
  held.forEach(k => rfb?.sendKey(k, null, false));
  held.clear();
}
for (const type of ['keydown', 'keyup']) {
  window.addEventListener(type, e => {
    const key = MODIFIERS[e.key];
    if (!rfb || !key || e.target === $('text')) return;
    if (type === 'keydown' && !held.has(key)) { held.add(key); rfb.sendKey(key, null, true); }
    if (type === 'keyup' && held.delete(key)) rfb.sendKey(key, null, false);
  }, true);
}
window.addEventListener('blur', release);

// 確定した文字（直接の入力、かな漢字変換、貼り付け）を送って空にする
function flush() {
  // 貼り付けのときに Control が残っていると、ショートカットになってしまう
  if (held.has(MODIFIERS.Control)) release();
  sendText(ime.value);
  ime.value = '';
}
ime.addEventListener('compositionstart', () => { composing = true; release(); ime.classList.add('composing'); });
ime.addEventListener('compositionend', () => { composing = false; ime.classList.remove('composing'); flush(); });
ime.addEventListener('input', e => { if (!composing && !e.isComposing) flush(); });

// 文字にならないキーと、ショートカット
const KEYS = {Enter: 0xff0d, Backspace: 0xff08, Tab: 0xff09, Escape: 0xff1b, Delete: 0xffff, Home: 0xff50, End: 0xff57,
  PageUp: 0xff55, PageDown: 0xff56, ArrowLeft: 0xff51, ArrowUp: 0xff52, ArrowRight: 0xff53, ArrowDown: 0xff54};
ime.addEventListener('keydown', e => {
  if (!rfb || composing || e.isComposing || e.keyCode === 229) return;
  const command = e.ctrlKey || e.metaKey;
  // 貼り付けは手元で行い、input で送る
  if (command && e.key.toLowerCase() === 'v') return;
  const key = KEYS[e.key] ?? (command && e.key.length === 1 ? e.key.toLowerCase().codePointAt(0) : null);
  if (key == null) return;
  e.preventDefault();
  rfb.sendKey(key, null);
});

// 画面を押したら、その場所で入力を受ける（変換の候補が近くに出る）
for (const type of ['mousedown', 'mouseup', 'touchend']) {
  $('screen').addEventListener(type, e => {
    const p = e.changedTouches?.[0] || e;
    ime.style.left = Math.min(p.clientX, innerWidth - 270) + 'px';
    ime.style.top = Math.min(p.clientY + 14, innerHeight - 32) + 'px';
    setTimeout(() => ime.focus({preventScroll: true}));
  }, true);
}

$('send').onclick = () => {
  sendText($('text').value);
  $('text').value = '';
  ime.focus({preventScroll: true});
};
$('text').onkeydown = e => { if (e.key === 'Enter' && !e.isComposing) $('send').click(); };

$('finish').onclick = async () => {
  $('finish').disabled = true;
  done = true;
  $('state').textContent = '登録しています…';
  try {
    const result = await call('/finish');
    if (window.opener && !window.opener.closed) {
      window.opener.showRecorded(result);
      window.close();
    } else {
      location.href = './#edit/' + result.scenario.id;
    }
  } catch (e) {
    $('state').textContent = e.message;
    $('finish').disabled = false;
  }
};

$('cancel').onclick = async () => {
  done = true;
  try {
    await call('/cancel');
    window.opener?.location.reload();
    window.close();
  } catch (e) { $('state').textContent = e.message; }
};

connect().catch(e => $('state').textContent = e.message);
