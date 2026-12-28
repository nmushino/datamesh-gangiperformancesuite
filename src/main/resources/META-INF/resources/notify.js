'use strict';
/* ベルの通知。テストの開始、定期実行、新しいレポート。画面を開いている間に調べ、閉じていた間の分は次に開いたときに出す */
const NOTIFY_KEY = 'gangi.notify';
const BELL_MAX = 30;
let bellRunning = false;

const bellLoad = () => {
  try { return JSON.parse(localStorage.getItem(NOTIFY_KEY)); } catch { return null; }
};
const bellSave = state => localStorage.setItem(NOTIFY_KEY, JSON.stringify(state));

function bellDraw(state) {
  const unread = state.items.filter(n => !n.read).length;
  $('bellCount').textContent = unread > 9 ? '9+' : unread;
  $('bellCount').hidden = !unread;
  $('bell').classList.toggle('running', bellRunning);
  const label = `通知（未読 ${unread}件${bellRunning ? '、テスト実行中' : ''}）`;
  $('bell').setAttribute('aria-label', label);
  $('bell').title = label;
  $('bellList').innerHTML = state.items.length ? state.items.map(n => `<li class="${n.read ? '' : 'unread'}"><a href="${esc(n.href)}">${esc(n.text)}
      <span class="muted">${esc(new Date(n.at).toLocaleString('ja-JP'))}</span></a></li>`).join('')
    : '<li class="muted">通知はありません。</li>';
}

async function bellCheck() {
  const [status, list, schedules] = await Promise.all([api('/run'), api('/reports'), api('/schedules')]);
  const old = bellLoad();
  const state = old || {items: [], runs: [], reports: [], schedules: {}};
  const push = (text, href) => state.items.unshift({text, href, at: Date.now(), read: false});
  bellRunning = !!status && !status.finished;
  if (bellRunning && !state.runs.includes(status.id)) {
    const scheduled = schedules.some(s => s.lastRunId === status.id);
    push(`${scheduled ? '定期実行' : 'テスト'}を実行中です：${status.scenarioName}`, '#running');
    state.runs = [status.id, ...state.runs].slice(0, BELL_MAX);
  }
  for (const r of [...list].reverse()) {
    // 初めて開いたときは、今あるレポートは知らせない
    if (old && !state.reports.includes(r.id)) {
      push(`レポートを作成しました：${reportName(r)}（${r.passed ? '合格' : '不合格'}）`, '#report/' + r.id);
    }
  }
  state.reports = list.map(r => r.id);
  for (const s of schedules) {
    const seen = state.schedules[s.id];
    if (old && s.lastMessage && seen !== s.lastMessage) push(`定期実行：${s.scenarioName}　${s.lastMessage.replace('T', ' ')}`, '#schedules');
  }
  state.schedules = Object.fromEntries(schedules.map(s => [s.id, s.lastMessage]));
  state.items = state.items.slice(0, BELL_MAX);
  bellSave(state);
  bellDraw(state);
}

/* 初期化の後に、消したレポートへの通知を残さない */
function bellForget() {
  const state = {items: [], runs: [], reports: [], schedules: {}};
  bellSave(state);
  bellDraw(state);
}

function bellStart() {
  const open = show => {
    $('bellPanel').hidden = !show;
    $('bell').setAttribute('aria-expanded', show);
  };
  const read = () => {
    const state = bellLoad();
    if (!state) return;
    state.items.forEach(n => { n.read = true; });
    bellSave(state);
    bellDraw(state);
  };
  // 開いている間は未読の印を残し、閉じたら既読にする
  const close = () => { if (!$('bellPanel').hidden) { open(false); read(); } };
  $('bell').onclick = () => { if ($('bellPanel').hidden) open(true); else close(); };
  document.addEventListener('click', e => { if (!e.target.closest('.bellWrap') || e.target.closest('#bellList a')) close(); });
  document.addEventListener('keydown', e => { if (e.key === 'Escape') close(); });
  const tick = () => bellCheck().catch(() => {}).finally(() => setTimeout(tick, 5000));
  tick();
}
