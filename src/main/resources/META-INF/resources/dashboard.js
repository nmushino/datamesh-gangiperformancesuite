'use strict';
/* ダッシュボード（ルート表示）。いまの実行状況と、直近の結果 */
let trendKey = '';

async function dashboard() {
  const [hosts, scenarioList, list, schedules, status, targets, disks] = await Promise.all(
    [api('/hosts'), api('/scenarios'), api('/reports'), api('/schedules'), api('/run'), api('/targets'), api('/disks')]);
  if (location.hash.slice(1) && location.hash !== '#dashboard') return;
  const at = v => new Date(v).toLocaleString('ja-JP', {month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit'});
  const verdict = r => r.passed ? '<span class="good">✓ 合格</span>' : '<span class="bad">✕ 不合格</span>';
  // 条件の違う回を混ぜないよう、対象とシナリオ構成が同じ回だけを比べる
  const key = r => hostOf(r.baseUrl) + '　' + r.scenarioName;
  const groups = [...new Set(list.map(key))];
  const latest = list[0];
  const before = latest && list.slice(1).find(r => key(r) === key(latest));
  const diff = before ? latest.comfortableUsers - before.comfortableUsers : 0;
  const count = (label, value, href) => `<a class="stat" href="${href}"><span class="muted">${label}</span><span class="big">${value}</span></a>`;
  view.innerHTML = `<div><h1>ダッシュボード</h1></div>
    <div class="dboard"><div class="dashMain">
    <section id="now"></section>
    <div class="stats">${count('登録ドメイン', hosts.length, '#domains')}${count('シナリオ', scenarioList.length, '#scenarios')}${count('レポート', list.length, '#reports')}${count('定期実行', schedules.length, '#schedules')}</div>
    ${latest ? `<div class="cols">
      <section><h2>最新の結果</h2><p class="muted">${esc(at(latest.startedAt))}　${esc(reportName(latest))}</p>
        <p class="big">${verdict(latest)}</p>
        <p class="muted">快適に使える人数</p><p class="big">${latest.comfortableUsers}人</p>
        <p class="muted">${before ? `同じ構成の前回 ${before.comfortableUsers}人から ${diff > 0 ? '+' : diff < 0 ? '−' : '±'}${Math.abs(diff)}人` : '同じ構成の前回はありません'}</p>
        <div class="actions"><a class="button" href="#report/${latest.id}">レポートを見る</a></div></section>
      <section><h2>快適に使える人数の推移</h2><label for="trendOf">対象とシナリオ構成</label>
        <select id="trendOf">${groups.map(g => `<option>${esc(g)}</option>`).join('')}</select><div id="trend"></div></section></div>
    <section><h2>最近のレポート</h2>${table(['開始日時', 'レポート名', '判定', '快適に使える上限'], list.slice(0, 5).map(r => [
      `<a class="when" href="#report/${r.id}">${esc(at(r.startedAt))}</a>`, esc(reportName(r)), verdict(r), r.comfortableUsers + '人']))}
      <p><a href="#reports">すべて見る</a></p></section>`
    : '<section><h2>最新の結果</h2><p class="muted">まだありません。</p></section>'}
    <section><h2>定期実行</h2>${schedules.length ? table(['シナリオ', '曜日・時刻', '状態'], schedules.map(s => [
      esc(s.scenarioName), s.days.map(d => WEEK[d - 1]).join('') + ' ' + esc(s.time), s.enabled ? '有効' : '停止中']))
    : '<p class="muted">まだありません。レポートの画面の「定期実行にする」で追加します。</p>'}</section></div>
    ${guideHtml(hosts.length, scenarioList.length, targets.length + disks.length, list.length)}</div>`;
  if (latest) {
    const draw = () => { trendKey = $('trendOf').value; $('trend').innerHTML = trendChart(list.filter(r => key(r) === trendKey).slice(0, 10).reverse(), at, $('trend').clientWidth); };
    // 最新の回が中止などで初めての構成だと線が引けないので、2件以上ある中で一番新しい構成を出す
    const auto = groups.find(g => list.filter(r => key(r) === g).length >= 2) || groups[0];
    $('trendOf').value = groups.includes(trendKey) ? trendKey : auto;
    $('trendOf').onchange = draw;
    draw();
    // 選んでいないときは、描き直すたびに選び直す
    if ($('trendOf').value === auto) trendKey = '';
  }
  const showNow = s => {
    $('now').innerHTML = s && !s.finished ? `<h2>実行中のテスト</h2><p>${esc(s.scenarioName)}</p>
      <p class="muted">経過 ${clock(s.elapsedSeconds)}　現在 ${s.users}人${s.remainingSeconds == null ? '' : `　あと${s.remainingExact ? '' : '約'} ${clock(s.remainingSeconds)}`}</p>
      <div class="actions"><a class="button" href="#running">実行状況を見る</a></div>`
    : '<div class="idle"><span class="muted">実行中のテストはありません。</span><a class="button" href="#test">テストを実行する</a></div>';
  };
  showNow(status);
  // ほかの画面や定期実行で始まったテストも映す。終わったら結果を描き直す
  let wasRunning = !!status && !status.finished;
  clearInterval(timer);
  timer = setInterval(async () => {
    try {
      const s = await api('/run');
      if (!$('now')) return;
      const isRunning = !!s && !s.finished;
      if (wasRunning && !isRunning) { wasRunning = false; await dashboard(); return; }
      wasRunning = isRunning;
      showNow(s);
    } catch (e) { say(e.message); }
  }, 3000);
}

/* はじめてから結果が出るまでの案内。監視Podは無くてもテストできる */
function guideHtml(hosts, scenarioCount, monitors, reportCount) {
  const steps = [
    {name: 'ドメイン登録', text: '試験する対象のドメインを登録します。', done: hosts, state: `${hosts}件を登録済み`, href: '#domains'},
    {name: 'シナリオ作成', text: '画面操作の記録か、HAR の取り込みで作ります。', done: scenarioCount, state: `${scenarioCount}件を作成済み`, href: '#scenarios'},
    {name: '監視Pod', text: 'テスト中の CPU、メモリ、ディスクを記録します。', done: monitors, state: `${monitors}件を登録済み`, href: '#pods', optional: true},
    {name: 'テスト実行', text: '人数と目標を決めて、負荷をかけます。', done: reportCount, state: `${reportCount}件の結果あり`, href: '#test'}];
  const next = steps.find(s => !s.done && !s.optional);
  return `<section class="dashGuide"><h2>はじめ方</h2><ol class="guide">${steps.map((s, i) => `<li class="${s === next ? 'next' : ''}">
    <strong>${i + 1}. ${s.name}${s.optional ? '（任意）' : ''}</strong><p class="muted">${s.text}</p>
    <span class="${s.done ? 'good' : 'muted'}">${s.done ? '✓ ' + s.state : s === next ? '次はここです' : 'まだありません'}</span>
    <a class="button" href="${s.href}">${s.name}へ</a></li>`).join('')}</ol></section>`;
}

/* 古い順に並んだレポートの、快適に使える人数。文字が縮まないよう、置き場所の幅に合わせて描く */
function trendChart(rows, at, width) {
  if (rows.length < 2) return `<p class="muted">この構成の結果は${rows.length}件です。2件以上で推移を表示します。</p>`;
  const W = Math.max(280, width), H = 230, left = 44, right = W - 24, top = 24, base = 188;
  // 目盛りは切りのよい数にする
  const peak = Math.max(1, ...rows.map(r => r.comfortableUsers)) * 1.15;
  const unit = 10 ** Math.floor(Math.log10(peak / 4));
  const step = Math.max(1, unit * [1, 2, 2.5, 5, 10].find(m => unit * m * 4 >= peak));
  const max = step * Math.ceil(peak / step);
  const ticks = Array.from({length: Math.round(max / step) + 1}, (_, i) => Math.round(i * step));
  const x = i => left + 16 + (right - left - 32) * i / (rows.length - 1);
  const y = v => base - (base - top) * v / max;
  const points = rows.map((r, i) => `${x(i)},${y(r.comfortableUsers)}`).join(' ');
  // 時刻は重ならない間隔で出す。最後の回は必ず出す
  const every = Math.ceil(72 / ((right - left) / rows.length));
  const day = r => new Date(r.startedAt).toLocaleDateString('ja-JP', {month: 'numeric', day: 'numeric'});
  const time = r => new Date(r.startedAt).toLocaleTimeString('ja-JP', {hour: '2-digit', minute: '2-digit'});
  return `<div class="trend"><svg viewBox="0 0 ${W} ${H}" role="img" aria-label="快適に使える人数の推移: ${rows.map(r => r.comfortableUsers + '人').join('、')}">
    ${ticks.map(t => `<line x1="${left}" x2="${right}" y1="${y(t)}" y2="${y(t)}" stroke="${t ? '#edf0f3' : '#b8c2cc'}"/>
      <text x="${left - 8}" y="${y(t) + 4}" text-anchor="end" font-size="12" fill="#616e7c">${t}</text>`).join('')}
    <text x="${left - 8}" y="12" text-anchor="end" font-size="12" fill="#616e7c">人</text>
    <polygon points="${x(0)},${base} ${points} ${x(rows.length - 1)},${base}" fill="#2746a8" fill-opacity=".08"/>
    <polyline points="${points}" fill="none" stroke="#2746a8" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"/>
    ${rows.map((r, i) => {
      const last = i === rows.length - 1, cx = x(i), cy = y(r.comfortableUsers);
      const tip = `${at(r.startedAt)}　${r.comfortableUsers}人　${r.passed ? '合格' : '不合格'}`;
      return `<a class="pt" href="#report/${r.id}" aria-label="${esc(tip)}"><title>${esc(tip)}</title>
        <circle cx="${cx}" cy="${cy}" r="16" fill="transparent"/>
        <circle class="dot" cx="${cx}" cy="${cy}" r="${last ? 6 : 4.5}" fill="${r.passed ? '#2746a8' : '#c0392b'}" stroke="#fff" stroke-width="2"/>
        <text x="${cx}" y="${cy - 12}" text-anchor="middle" font-size="${last ? 14 : 12}" font-weight="${last ? 700 : 400}" fill="#1f2933">${r.passed ? '' : '✕ '}${r.comfortableUsers}</text></a>
        ${(rows.length - 1 - i) % every ? '' : `<text x="${cx}" y="${base + 18}" text-anchor="middle" font-size="12" fill="#616e7c">${esc(time(r))}</text>
          <text x="${cx}" y="${base + 33}" text-anchor="middle" font-size="11" fill="#8692a0">${esc(day(r))}</text>`}`;
    }).join('')}</svg></div>
    <p class="muted">点を押すと、その回のレポートを開きます。✕ の赤い点は不合格です。</p>`;
}
