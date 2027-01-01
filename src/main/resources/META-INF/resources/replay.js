// 記録用ブラウザでのシナリオの再生を、画面転送で見る。
import RFB from './api/record/novnc/core/rfb.js';

const $ = id => document.getElementById(id);
const query = new URLSearchParams(location.search);
let timer = null, started = false;

async function call(path, body) {
  const response = await fetch('api/record' + path, body === undefined ? {} : {
    method: 'POST', headers: {'X-Gangi': '1', 'Content-Type': 'application/json'}, body: JSON.stringify(body)});
  const text = await response.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { /* 本文が JSON でない */ }
  if (!response.ok) throw new Error(json?.message || json?.details || `失敗しました (${response.status})`);
  return json;
}

async function watch() {
  const {ticket} = await call('/ticket', {});
  const url = new URL('record/screen?ticket=' + ticket, location.href);
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:';
  const rfb = new RFB($('screen'), url.href);
  rfb.scaleViewport = true;
  // 文字がにじまないように、画質を最高にする (通信は手元か同じ Pod なので軽い)
  rfb.qualityLevel = 9;
  rfb.viewOnly = true;
}

async function refresh() {
  const {replay} = await call('');
  if (!replay) return;
  $('progress').replaceChildren(...replay.steps.map(step => {
    const item = document.createElement('span');
    const part = (text, cls) => Object.assign(document.createElement('span'), {textContent: text, className: cls});
    item.append(`${step.name}：`, part(step.state + (step.error ? ' ' + step.error : ''),
      step.state === '成功' ? 'st st-ok' : step.state === '失敗' ? 'st st-ng' : ''));
    // 色の決め方は report.js の statusClass と同じ
    if (step.status) item.append(' ', part('HTTP ' + step.status,
      'st ' + (step.status >= 200 && step.status < 300 ? 'st-ok' : step.status >= 400 ? 'st-ng' : 'st-warn')));
    return item;
  }));
  if (replay.done) {
    clearInterval(timer);
    $('state').textContent = replay.steps.every(s => s.state === '成功') ? '終了しました：すべて成功' : '終了しました：失敗があります';
    await reflect();
  }
}

/* 開いた元のプレビュー画面に、結果を渡す */
async function reflect() {
  if (!window.opener || window.opener.closed || !window.opener.showReplayed) return;
  const {steps, actions} = await call('/replay');
  if (window.opener.showReplayed(query.get('id'), Number(query.get('row') || 0), steps, actions)) {
    $('state').append('（結果はプレビュー画面に反映しました。1秒後に閉じます）');
    // 最後の画面が見えるように少し待つ。結果を渡せなかった場合は、ここに来ないので閉じない
    setTimeout(() => { stop(); window.close(); }, 1000);
  }
}

$('start').onclick = async () => {
  $('start').disabled = true;
  $('state').textContent = 'ブラウザを起動しています…';
  try {
    await call('/replay', {scenarioId: query.get('id'), row: Number(query.get('row') || 0)});
    started = true;
    $('state').textContent = '実行中（見るだけの画面です）';
    await watch();
    timer = setInterval(() => refresh().catch(e => $('state').textContent = e.message), 700);
  } catch (e) {
    $('state').textContent = e.message;
    $('start').disabled = false;
  }
};

// ブラウザは1つなので、閉じるときに止めて次に使えるようにする
const stop = () => {
  if (!started) return;
  started = false;
  fetch('api/record/cancel', {method: 'POST', headers: {'X-Gangi': '1'}, keepalive: true});
};
$('close').onclick = () => { stop(); window.close(); };
window.addEventListener('pagehide', stop);

// プレビューの「画面で実行」から開いたときは、そのまま始める。
// リンクを開いただけや再読み込みで注文が送られないよう、ボタンを押した印は1回だけ使う
const pressed = JSON.parse(localStorage.getItem('gangi.replay') || 'null');
localStorage.removeItem('gangi.replay');
if (pressed && pressed.id === query.get('id') && pressed.row === Number(query.get('row') || 0)
    && Date.now() - pressed.at < 15000) {
  $('start').click();
}
