// 記録用ブラウザの画面を表示し、終了したらシナリオに登録する。
import RFB from './api/record/novnc/core/rfb.js';

const $ = id => document.getElementById(id);
let rfb = null;
let done = false;

async function call(path) {
  const response = await fetch('api/record' + path, {method: 'POST', headers: {'X-Kaidan': '1'}});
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
  rfb.addEventListener('connect', () => $('state').textContent = '記録中：下の画面を操作してください（最長15分）');
  rfb.addEventListener('disconnect', () => { if (!done) $('state').textContent = '画面の接続が切れました。再読み込みしてください'; });
}

$('send').onclick = () => {
  if (!rfb) return;
  for (const c of $('text').value) {
    const code = c.codePointAt(0);
    rfb.sendKey(code < 0x100 ? code : 0x01000000 + code, null);
  }
  $('text').value = '';
  rfb.focus();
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
