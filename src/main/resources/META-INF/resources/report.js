/* 画面と HTML 書き出しで共通のレポート表示。書き出したファイルにも丸ごと埋め込む。 */
const esc = v => String(v ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
/* HTTP ステータスの色：2XX は緑、4XX・5XX は赤、それ以外（3XX、応答なしなど）は黄色 */
const statusClass = code => code >= 200 && code < 300 ? 'st-ok' : code >= 400 ? 'st-ng' : 'st-warn';
const statusBadge = (code, label = code) => `<span class="st ${statusClass(Number(code))}">${label || '—'}</span>`;
const resultBadge = (ok, message = '') => ok ? '<span class="st st-ok">✓ 成功</span>' : `<span class="st st-ng">✕ ${esc(message || '失敗')}</span>`;
const table = (heads, rows) => `<div class="scroll"><table><thead><tr>${heads.map(h => `<th scope="col">${h}</th>`).join('')}</tr></thead>
  <tbody>${rows.map(r => `<tr>${r.map(c => `<td>${c}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`;

// 監視の値は 0.1 秒の単位で記録するので、表示は秒の端数を切り捨てる
const clock = t => {
  const s = Math.floor(t);
  return (s >= 3600 ? Math.floor(s / 3600) + ':' + String(Math.floor(s / 60) % 60).padStart(2, '0') : Math.floor(s / 60))
    + ':' + String(s % 60).padStart(2, '0');
};

const roles = {app: 'アプリ', db: 'DB', load: '負荷をかける側', other: 'その他'};
const COLORS = ['#1b57b8', '#c2510c', '#00755e', '#7b3fb5', '#b0224a', '#52606d'];
// 上限が無いと割合を出せないので、使用量をそのまま見せる
const percent = (v, used, unit) => v == null ? `<span class="muted">${used ? Math.round(used) + ' ' + unit + '（上限なし）' : '値なし'}</span>`
  : `<span class="bar"><i class="${v >= 80 ? 'hot' : ''}" style="width:${Math.min(100, v)}%"></i></span>${Math.round(v)}%`;

/*
 * 監視対象ごとに1段。左に CPU・メモリ、右に Java のヒープ・GC を置き、仮想ユーザー数を重ねる。
 * 左の軸が使用率、右の軸が人数。値は、マウスを乗せると出る（書き出した HTML でも使える）。
 */
const USAGE_PAIRS = [
  {title: 'CPU・メモリ', note: '100% は Pod に設定した上限です。Pod が複数あるときは平均です。',
    series: [['CPU使用率', 'cpuAvg', '#257de0', '', 80], ['メモリ使用率', 'memoryAvg', '#f47230', '', 90]]},
  {title: 'Java のヒープ・GC', note: 'ヒープは Java が使える最大を 100%、GC は直近2秒間で、メモリの片付けにより処理が止まった時間の割合です。Pod が複数あるときは一番高い値です。',
    series: [['ヒープ使用率', 'heapPercent', '#00b894', '', 90], ['GC で止まった時間', 'gcPercent', '#6a4ce2', '', 10]]}
];
const usageKey = (color, dash, text) => `<span><svg width="22" height="8" aria-hidden="true"><line x1="0" x2="22" y1="4" y2="4" stroke="${color}" stroke-width="2.5" stroke-dasharray="${dash}"/></svg> ${text}</span>`;

function usageCharts(monitors) {
  const rows = (monitors || []).map(m => {
    const cards = USAGE_PAIRS.map(pair => pairChart(m, pair)).filter(Boolean);
    if (!cards.length) return '';
    const pods = m.samples.map(s => s.pods), first = pods[0], last = pods.at(-1), most = Math.max(...pods);
    const count = first === most && last === most ? most + '台' : `${first}台 → ${most}台${last === most ? '' : ' → ' + last + '台'}`;
    return `<div><h3 class="usageName">${esc(m.name)}　<span class="muted">Pod ${count}</span></h3><div class="usage">${cards.join('')}</div></div>`;
  }).join('');
  return rows && `<div class="usageRows">${rows}</div>`;
}

function pairChart(m, {title, note, series}) {
  const p = m.samples;
  const used = series.filter(([, key]) => p.some(s => s[key] != null));
  if (!used.length) return '';
  const end = Math.max(1, p.at(-1).second);
  const peaks = used.map(([, key]) => Math.max(...p.map(s => s[key]).filter(v => v != null)));
  const top = Math.max(100, Math.ceil(Math.max(...peaks) / 20) * 20);
  const users = Math.ceil(Math.max(1, ...p.map(s => s.users)) * 1.1 / 4) * 4;
  const x = t => 48 + 436 * t / end, y = v => 192 - 172 * v / top, u = v => 192 - 172 * v / users;
  const text = (px, py, anchor, body) => `<text x="${px}" y="${py}" text-anchor="${anchor}" font-size="17" fill="#52606d">${body}</text>`;
  const stairs = p.map((s, i) => (i ? `${x(s.second)},${u(p[i - 1].users)} ` : '') + `${x(s.second)},${u(s.users)}`).join(' ');
  const tips = p.map(s => [x(s.second), clock(s.second), [
    ...used.map(([label, key, color]) => [label, s[key] == null ? '値なし' : num(s[key]) + '%', color]),
    ['仮想ユーザー数', s.users + '人', '#3d4852'], ['Pod', s.pods + '台', '#94a3b8']]]);
  return `<section data-tips="${esc(JSON.stringify(tips))}"><h2>${title}</h2>
    <div class="legend usageKey">${used.map(([label, , color, dash, warn], i) => usageKey(color, dash, `${label}　最大 ${num(peaks[i])}%`
      + (peaks[i] >= warn ? ` <span class="st st-ng">▲ ${warn}%以上</span>` : ''))).join('')}${usageKey('#3d4852', '10 6', `仮想ユーザー数　最大 ${Math.max(...p.map(s => s.users))}人`)}</div>
    <div class="usagePlot"><svg viewBox="0 0 540 224" role="img" aria-label="${esc(m.name)}の${title}と仮想ユーザー数">
    ${[0, .5, 1].map(f => `<line x1="48" x2="484" y1="${y(top * f)}" y2="${y(top * f)}" stroke="#e1e6ea"/>`
      + text(40, y(top * f) + 5, 'end', Math.round(top * f) + '%') + text(492, y(top * f) + 5, 'start', Math.round(users * f) + '人')).join('')}
    <polyline fill="none" stroke="#3d4852" stroke-width="1.5" stroke-dasharray="10 6" points="${stairs}"/>
    ${used.map(([, key, color, dash]) => {
      const points = p.filter(s => s[key] != null);
      return `<polyline fill="none" stroke="${color}" stroke-width="2.5" stroke-dasharray="${dash}" stroke-linejoin="round" points="${points.map(s => `${x(s.second)},${y(s[key])}`).join(' ')}"/>`
        + (points.length > 40 ? '' : points.map(s => `<circle cx="${x(s.second)}" cy="${y(s[key])}" r="3" fill="${color}"/>`).join(''));
    }).join('')}
    ${text(48, 218, 'start', '0:00')}${text(266, 218, 'middle', clock(Math.round(end / 2)))}${text(484, 218, 'end', clock(end))}<line class="usageCursor" y1="20" y2="192" stroke="#8593a0" hidden=""/></svg></div>
    <p class="muted usageNote">${note}</p></section>`;
}
/* 人数を戻してから、応答時間が目標内の点が3つ続くまでの秒数。戻らなければ null */
function recovery(r) {
  const key = `p${percentileOf(r.config)}Ms`, peak = r.series.map(p => p.users).lastIndexOf(r.config.maxUsers);
  const after = r.series.slice(peak + 1);
  if (peak < 0 || !after.length) return null;
  const at = after.findIndex((p, i) => after.slice(i, i + 3).every(q => q[key] <= r.config.goalP95Seconds * 1000));
  return at < 0 ? null : after[at].second - r.series[peak].second;
}

function comfortCard(r, card) {
  const l = r.limit;
  if (r.config.mode === 'spike') {
    const after = recovery(r);
    return card('急増に耐えられる人数', r.comfortableUsers >= r.config.maxUsers ? r.config.maxUsers + '人' : '耐えられない', `${r.config.startUsers}人から${r.config.maxUsers}人へ一度に増やした結果`)
      + card('元に戻るまで', after == null ? '戻らない' : after + '秒', '人数を戻してから、応答時間が目標内に落ち着くまで');
  }
  if (!l) return card('快適に使える上限', r.comfortableUsers + '人', '試した負荷レベルのうち目標内の最大人数');
  if (!l.rounds.length) return card('快適に使える上限', '未測定', '測り終える前に停止しました');
  const soak = l.soakPassed == null ? '' : l.soakPassed ? '　持続確認は目標内' : '　<span class="ng">持続確認は超過</span>';
  if (l.reachedMax) return card('快適に使える上限', l.limit + '人以上', '最大人数まで目標内でした。最大を上げて測り直せます' + soak);
  if (!l.limit) return card('快適に使える上限', '0人', '最小の刻みでも目標を超えました' + soak);
  const count = l.rounds.length + '回の測定で' + l.low + '〜' + l.high + '人';
  return card('快適に使える上限', '約' + l.limit + '人', (l.complete ? count : '途中で停止：' + count) + soak);
}


const num = v => v == null ? '—' : Math.abs(v) >= 100 ? Math.round(v).toLocaleString('ja-JP') : String(Math.round(v * 100) / 100);
const sec = ms => ms == null ? '—' : (ms / 1000).toFixed(2);

/*
 * 時間の推移のグラフ。左の軸が値、右の軸がユーザー数。
 * data は bindCharts が、マウスを乗せた位置の値を出すのに使う。
 */
const PLOT = {left: 46, right: 514, top: 24, bottom: 232, width: 560, height: 256};
const USERS_COLOR = '#16325c';

function sample(points) {
  const step = Math.max(1, Math.ceil(points.length / 300));
  return points.filter((_, i) => i % step === 0);
}

let chartSeq = 0;
function timeChart(title, p, {gaps, lines, unit, goal, tips, count, floor = 0, goalLabel = '目標'}) {
  const {left, right, top, bottom, width, height} = PLOT;
  const used = lines.filter(l => p.some(q => q[l.key] != null));
  const value = (q, l) => (q[l.key] || 0) / (l.scale || 1);
  // 目盛りは4等分。切りのよい値にする
  const raw = (Math.max(goal || 0, ...used.flatMap(l => p.map(q => value(q, l)))) * 1.1 || 1) / 4;
  const unitStep = 10 ** Math.floor(Math.log10(raw));
  // floor は軸の上端の下限。件数のように整数の値で、0.5 の目盛りが出ないようにする
  const max = Math.max(floor, 4 * unitStep * [1, 2, 2.5, 5, 10].find(m => m * unitStep >= raw));
  const users = Math.ceil(Math.max(1, ...p.map(q => q.users)) * 1.1 / 4) * 4;
  const x = i => left + (right - left) * i / Math.max(1, p.length - 1);
  const y = v => bottom - (bottom - top) * v / max;
  const uy = v => bottom - (bottom - top) * v / users;
  // gaps を指定したグラフは、値の無い時刻を 0 にせず飛ばして線を結ぶ
  const line = (f, key) => p.map((q, i) => gaps && key && q[key] == null ? '' : `${x(i).toFixed(1)},${f(q).toFixed(1)}`).filter(Boolean).join(' ');
  const id = 'fill' + ++chartSeq;
  const ticks = p.length > 1 ? [0, 1, 2, 3, 4, 5].map(f => Math.round(f * (p.length - 1) / 5)) : [0];
  const series = [...used.map(l => ({...l, ys: p.map(q => y(value(q, l)).toFixed(1))})),
    {label: 'ユーザー数', color: USERS_COLOR, ys: p.map(q => uy(q.users).toFixed(1))}];
  return `<section class="tchart" data-tips="${esc(JSON.stringify(tips))}"><h2>${title}</h2>${count ? `<p class="chart-count">${count}</p>` : ''}
    <div class="plot"><svg viewBox="0 0 ${width} ${height}" role="img" aria-label="${title}">
      <defs>${used.map((l, n) => `<linearGradient id="${id}-${n}" x1="0" x2="0" y1="0" y2="1"><stop offset="0" stop-color="${l.color}" stop-opacity=".45"/><stop offset="1" stop-color="${l.color}" stop-opacity=".12"/></linearGradient>`).join('')}</defs>
      <text x="${left - 8}" y="11" text-anchor="end">${unit}</text><text x="${right + 8}" y="11">人</text>
      ${[0, .25, .5, .75, 1].map(f => `<line class="grid-line" x1="${left}" x2="${right}" y1="${y(max * f)}" y2="${y(max * f)}"/>
        <text x="${left - 8}" y="${y(max * f) + 4}" text-anchor="end">${num(max * f)}</text>
        <text x="${right + 8}" y="${y(max * f) + 4}">${num(users * f)}</text>`).join('')}
      ${ticks.map(i => `<line class="grid-line dot" x1="${x(i)}" x2="${x(i)}" y1="${top}" y2="${bottom}"/>`).join('')}
      ${used.map((l, n) => l.fill ? `<polygon fill="url(#${id}-${n})" points="${x(0)},${bottom} ${line(q => y(value(q, l)))} ${x(p.length - 1)},${bottom}"/>` : '').join('')}
      ${used.map(l => `<polyline fill="none" stroke="${l.color}" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round" points="${line(q => y(value(q, l)), l.key)}"/>`).join('')}
      <polyline fill="none" stroke="${USERS_COLOR}" stroke-width="2.4" stroke-linejoin="round" points="${line(q => uy(q.users))}"/>
      ${goal ? `<line class="goal" x1="${left}" x2="${right}" y1="${y(goal)}" y2="${y(goal)}"/>` : ''}
      ${[...new Set(ticks)].map(i => `<text x="${x(i)}" y="${height - 6}" text-anchor="middle">${clock(p[i]?.second || 0)}</text>`).join('')}
      <g class="cursor" hidden><line y1="${top}" y2="${bottom}"/>
        ${series.map(l => `<circle class="halo" r="11" fill="${l.color}" data-ys="${l.ys.join(' ')}"/><circle r="4" fill="${l.color}" data-ys="${l.ys.join(' ')}"/>`).join('')}</g>
    </svg></div>
    <div class="legend">${series.map(l => `<span><i style="background:${l.color}"></i>${l.label}</span>`).join('')}
      ${goal ? `<span><i class="dash"></i>${goalLabel} ${num(goal)}${unit}</span>` : ''}</div></section>`;
}

/* 応答時間と処理件数を左右に並べる。マウスを乗せた時刻は、両方のグラフで示す */
function loadCharts(points, {goal, pk, pn, requests, failed, runs, pageViews}) {
  // 記録は1秒あたりの件数。間引いた点にも、そこまでの累計を持たせる
  let sum = 0, last = 0;
  const p = sample(points.map(q => {
    sum += q.rps * Math.max(1, q.second - last);
    last = q.second;
    return {...q, sum: Math.round(sum)};
  }));
  if (!p.length) return '';
  const seconds = v => v == null ? '—' : num(v / 1000) + '秒';
  const tips = rows => p.map(q => [clock(q.second), rows(q)]);
  const users = q => ['ユーザー数', q.users + '人', USERS_COLOR];
  const response = [
    {key: pk, label: `p${pn}`, color: '#5b8fe0', scale: 1000, fill: true}, {key: 'avgMs', label: '平均', color: '#1baf7a', scale: 1000},
    {key: 'p50Ms', label: '中央値', color: '#7b4fc9', scale: 1000}, {key: 'p99Ms', label: 'p99', color: '#d98a00', scale: 1000}];
  const through = [{key: 'rps', label: '処理件数', color: '#1baf7a', fill: true}, {key: 'errorRps', label: 'エラー', color: '#d03b3b', fill: true},
    {key: 'pv', label: 'ページビュー', color: '#7b4fc9'}];
  return `<div class="cols timeCharts">
    ${timeChart('応答時間とユーザー数（秒）', p, {unit: '秒', goal, lines: response,
      count: `トランザクション（リクエスト） ${num(requests)}件${runs ? `　シナリオ実行 ${num(runs)}回` : ''}`,
      tips: tips(q => [...response.map(l => [l.label, seconds(q[l.key]), l.color]), ['件数', num(q.rps) + '件/秒', '#94a3b8'], ['累計', '約' + num(q.sum) + '件', '#94a3b8'], users(q)])})}
    ${timeChart('処理件数・エラーとユーザー数（件/秒）', p, {unit: '件/秒', lines: through,
      count: `合計 ${num(requests)}件${failed == null ? '' : `（成功 ${num(requests - failed)}件、失敗 ${num(failed)}件）`}${pageViews == null ? '' : `　ページビュー ${num(pageViews)}件`}`,
      tips: tips(q => [['処理件数', num(q.rps) + '件/秒', '#1baf7a'], ['累計', '約' + num(q.sum) + '件', '#1baf7a'], ...(q.pv == null ? [] : [['ページビュー', num(q.pv) + '件/秒', '#7b4fc9']]), ['エラー', num(q.errorRps) + '件/秒', '#d03b3b'], ['エラー率', num(q.errorPercent) + '%', '#d03b3b'], users(q)])})}
    ${p.some(q => q.waiting != null) ? connectionCharts(p, users) : ''}</div>`;
}
/* 負荷をかける側の同時接続と、送受信した本文の量。記録の無い以前のレポートでは出さない */
function connectionCharts(p, users) {
  const chart = (title, unit, lines) => timeChart(title, p, {unit, lines,
    tips: p.map(q => [clock(q.second), [...lines.map(l => [l.label, q[l.key] == null ? '値なし' : num(q[l.key]) + unit, l.color]), users(q)]])});
  return chart('同時接続数とユーザー数（本）', '本', [{key: 'connections', label: '開いている接続', color: '#257de0', fill: true},
      {key: 'waiting', label: '応答待ち', color: '#d98a00'}])
    + chart('送受信量とユーザー数（MB/秒）', 'MB/秒', [{key: 'receivedMb', label: '受信', color: '#1baf7a', fill: true},
      {key: 'sentMb', label: '送信', color: '#7b4fc9'}]);
}

/* 実行中の画面は1秒ごとに描き直すので、マウスの位置を覚えておいて出し直す */
let hovered = null;

const tipRows = (time, rows) => `<strong>${time}</strong>${rows.map(([k, v, color]) => `<div><i style="background:${color}"></i><span>${k} : </span><b>${v}</b></div>`).join('')}`;

/* 監視対象のグラフ。マウスを乗せた時刻は全部のグラフに線で示し、値は乗せたグラフに出す */
function bindUsage(root) {
  root.querySelectorAll('.usageRows').forEach(box => {
    const charts = [...box.querySelectorAll('.usagePlot')].map(plot => {
      plot.insertAdjacentHTML('beforeend', '<div class="tip-box" hidden></div>');
      return {plot, svg: plot.querySelector('svg'), tips: JSON.parse(plot.closest('section').dataset.tips),
        cursor: plot.querySelector('.usageCursor'), tip: plot.querySelector('.tip-box')};
    });
    const hide = () => { hovered = null; charts.forEach(c => { c.cursor.setAttribute('hidden', ''); c.tip.hidden = true; }); };
    charts.forEach((chart, n) => {
      chart.svg.onpointerleave = hide;
      chart.svg.onpointermove = chart.svg.onpointerdown = e => {
        hovered = {usage: true, n, clientX: e.clientX, clientY: e.clientY};
        const rect = chart.svg.getBoundingClientRect();
        const at = (e.clientX - rect.left) / rect.width * 540;
        const [x, time, rows] = chart.tips.reduce((a, b) => Math.abs(b[0] - at) < Math.abs(a[0] - at) ? b : a);
        charts.forEach(other => {
          other.cursor.removeAttribute('hidden');
          other.cursor.setAttribute('x1', x);
          other.cursor.setAttribute('x2', x);
          other.tip.hidden = other !== chart;
        });
        chart.tip.innerHTML = tipRows(time, rows);
        const px = x / 540 * rect.width;
        chart.tip.style.left = (x > 270 ? px - chart.tip.offsetWidth - 14 : px + 14) + 'px';
        chart.tip.style.top = Math.max(0, Math.min(e.clientY - rect.top + 8, rect.height - chart.tip.offsetHeight)) + 'px';
      };
    });
    const at = hovered?.usage && charts[hovered.n]?.svg;
    if (at) {
      const rect = at.getBoundingClientRect();
      if (hovered.clientY >= rect.top && hovered.clientY <= rect.bottom) at.onpointermove(hovered);
    }
  });
}

function bindCharts(root) {
  bindVersus(root);
  bindUsage(root);
  root.querySelectorAll('.timeCharts').forEach(box => {
    const charts = [...box.querySelectorAll('.tchart')].map(section => {
      const plot = section.querySelector('.plot');
      plot.insertAdjacentHTML('beforeend', '<div class="tip-box" hidden></div>');
      return {plot, tips: JSON.parse(section.dataset.tips), cursor: plot.querySelector('.cursor'), tip: plot.querySelector('.tip-box')};
    });
    const hide = () => { hovered = null; charts.forEach(c => { c.cursor.setAttribute('hidden', ''); c.tip.hidden = true; }); };
    charts.forEach((chart, n) => {
      const svg = chart.plot.querySelector('svg');
      svg.onpointerleave = hide;
      svg.onpointermove = svg.onpointerdown = e => {
        hovered = {n, clientX: e.clientX, clientY: e.clientY};
        const rect = svg.getBoundingClientRect();
        const last = chart.tips.length - 1;
        const at = ((e.clientX - rect.left) / rect.width * PLOT.width - PLOT.left) / (PLOT.right - PLOT.left);
        const i = Math.max(0, Math.min(last, Math.round(at * last)));
        const x = PLOT.left + (PLOT.right - PLOT.left) * i / Math.max(1, last);
        charts.forEach(other => {
          other.cursor.removeAttribute('hidden');
          const line = other.cursor.querySelector('line');
          line.setAttribute('x1', x);
          line.setAttribute('x2', x);
          other.cursor.querySelectorAll('circle').forEach(c => { c.setAttribute('cx', x); c.setAttribute('cy', c.dataset.ys.split(' ')[i]); });
          other.tip.hidden = other !== chart;
        });
        const [time, rows] = chart.tips[i];
        chart.tip.innerHTML = tipRows(time, rows);
        // マウスの近くに出す。右半分では左側に出し、下にはみ出さないようにする
        const px = x / PLOT.width * rect.width;
        chart.tip.style.left = (x > PLOT.width / 2 ? px - chart.tip.offsetWidth - 14 : px + 14) + 'px';
        chart.tip.style.top = Math.max(0, Math.min(e.clientY - rect.top + 8, rect.height - chart.tip.offsetHeight)) + 'px';
      };
    });
    const at = hovered && !hovered.usage && charts[hovered.n]?.plot.querySelector('svg');
    if (at) {
      const rect = at.getBoundingClientRect();
      // スクロールでグラフから外れていれば、出さない
      if (hovered.clientY >= rect.top && hovered.clientY <= rect.bottom) at.onpointermove(hovered);
    }
  });
}

/* カードの下に出す小さな推移。値は大きなグラフで読むので、形だけを示す */
function spark(values) {
  const list = sample(values.filter(v => v != null).map(Number));
  if (list.length < 2) return '';
  const top = Math.max(...list) || 1;
  const points = list.map((v, i) => `${(100 * i / (list.length - 1)).toFixed(1)},${(30 - 28 * v / top).toFixed(1)}`).join(' ');
  return `<svg class="spark" viewBox="0 0 100 32" preserveAspectRatio="none" aria-hidden="true"><polygon points="0,32 ${points} 100,32"/><polyline points="${points}" vector-effect="non-scaling-stroke"/></svg>`;
}

/* 1秒ごとの件数から、累計の推移を作る */
function cumulative(series, value) {
  let sum = 0, last = 0;
  return series.map(p => {
    sum += (value(p) || 0) * Math.max(1, p.second - last);
    last = p.second;
    return sum;
  });
}

// 文字列のおおよその幅（em）。大きな数値は、この幅からカードに収まる文字の大きさを決める
function textEm(text) {
  return [...String(text).replace(/<[^>]*>/g, '')].reduce((w, c) => w + (c.charCodeAt(0) > 255 ? 1 : .62), 0) || 1;
}

function kpi(label, value, unit, tone, trend) {
  return `<div class="kpi ${tone || ''}"><div>${label}</div><strong style="--em:${textEm(value)}"><span>${value}</span><wbr><small>${unit}</small></strong>${trend ? spark(trend) : ''}</div>`;
}

/* 人数を変えない10分以上の試験で、Pod あたりのメモリが前半・中盤・後半と増え続けていたら知らせる */
function memoryGrowth(r) {
  if (r.config.startUsers !== r.config.maxUsers || r.durationSeconds < 600) return [];
  return r.monitors.flatMap(m => {
    // 始まった直後は、準備で増えるので除く
    const samples = m.samples.filter(s => s.second >= r.durationSeconds * 0.1 && s.pods > 0 && s.memoryMiB > 0);
    if (samples.length < 12) return [];
    const third = Math.floor(samples.length / 3);
    const mean = (list, f) => list.reduce((n, s) => n + f(s), 0) / list.length;
    const parts = [samples.slice(0, third), samples.slice(third, -third), samples.slice(-third)];
    const [first, middle, last] = parts.map(p => mean(p, s => s.memoryMiB / s.pods));
    if (!(last > first * 1.1 && middle > first && last > middle)) return [];
    const hours = (mean(parts[2], s => s.second) - mean(parts[0], s => s.second)) / 3600;
    return [`${m.name} のメモリが増え続けています（Pod あたり ${Math.round(first)} → ${Math.round(last)} MiB、1時間あたり約 ${Math.round((last - first) / hours)} MiB）`];
  });
}

/* 前回より 10% を超えて悪くなったら「悪化」とする */
const TOLERANCE = 0.1;

function changes(r, base) {
  const rows = [];
  // higherIsBetter: 大きいほど良い値。floor: これより小さい差は測定の揺れとみなす
  const add = (label, before, now, unit, higherIsBetter, floor) => {
    if (before == null || now == null) return;
    const diff = now - before, worse = higherIsBetter ? -diff : diff;
    const limit = Math.max(floor, Math.abs(before) * TOLERANCE);
    rows.push({label, before, now, unit, diff, state: worse > limit ? 'worse' : -worse > limit ? 'better' : 'same'});
  };
  add('快適に使える上限', base.comfortableUsers, r.comfortableUsers, '人', true, 0);
  add('処理能力の上限', base.peakRps, r.peakRps, '件/秒', true, 1);
  add('エラー率（全体）', base.total?.errorPercent, r.total?.errorPercent, '%', false, 1);
  // 応答時間は、同じ人数の負荷レベルどうしを比べる
  const n = comparedPercentile(r, base), key = `p${n}Ms`;
  const stage = (report, users) => report.stages.find(s => s.users === users);
  [...new Set(r.stages.map(s => s.users))].sort((a, b) => a - b).forEach(users => {
    const before = stage(base, users), now = stage(r, users);
    if (before && now) add(`p${n} 応答時間（${users}人）`, before[key] / 1000, now[key] / 1000, '秒', false, 0.05);
  });
  return rows;
}

/* 付けた名前があれば、シナリオ名の代わりに出す */
const reportName = r => r.title || r.scenarioName;

/* 合否に使う値。指定が無い以前のレポートは p95 */
const percentileOf = c => c.percentile === 90 ? 90 : 95;
/* 比べる値は今回の指定に合わせる。以前のレポートに p90 が無ければ p95 */
const comparedPercentile = (r, base) =>
  percentileOf(r.config) === 90 && [...r.stages, ...base.stages].every(s => s.p90Ms != null) ? 90 : 95;

/* 比較は、前と後を左右に並べる。目盛りは左右で同じにする */
const VS = {width: 520, height: 240, left: 52, right: 500, top: 14, bottom: 208, colors: ['#6b7a8f', '#2a78d6']};

/* 同じ人数を何度も測った区間は平均して、人数順に並べる */
function byUsers(report, key, scale) {
  const sum = new Map();
  report.stages.forEach(q => {
    if (q[key] == null) return;
    const [total, count] = sum.get(q.users) || [0, 0];
    sum.set(q.users, [total + q[key] / scale, count + 1]);
  });
  return [...sum].map(([u, [total, count]]) => [u, total / count]).sort((a, b) => a[0] - b[0]);
}

/* lower は「小さいほど良い」。null は良し悪しを決めない */
function duel(title, series, {unit, xUnit, names, goal = null, lower = null, subs = ['', '']}) {
  const all = [...series[0], ...series[1]];
  if (!all.length) return '';
  const nice = v => { const step = 10 ** Math.floor(Math.log10(v / 4)); return 4 * step * [1, 2, 2.5, 5, 10].find(m => m * step >= v / 4); };
  // 時間の軸は、記録の終わりまで
  const last = Math.max(1, ...all.map(q => q[0]));
  const right = xUnit === '秒' ? last : nice(last), top = nice(Math.max(goal || 0, ...all.map(q => q[1])) * 1.1 || 1);
  const x = v => VS.left + (VS.right - VS.left) * v / right, y = v => VS.bottom - (VS.bottom - VS.top) * v / top;
  const peaks = series.map(list => list.length ? Math.max(...list.map(q => q[1])) : null);
  const gap = peaks[0] && peaks[1] != null ? (peaks[1] - peaks[0]) / peaks[0] * 100 : null;
  const same = gap != null && Math.abs(gap) <= 10;
  const badge = gap == null ? '<span class="delta">比べられません</span>'
    : `<span class="delta ${same || lower == null ? '' : (gap < 0) === lower ? 'good' : 'bad'}">${same ? 'ほぼ同じ' : gap > 0 ? '▲ 増加' : '▼ 減少'}　${gap > 0 ? '+' : ''}${num(gap)}%</span>`;
  const maps = series.map(list => new Map(list));
  const hover = [...new Set(all.map(q => q[0]))].sort((a, b) => a - b).map(at => ({x: x(at), label: num(at) + xUnit,
    ys: maps.map(m => m.has(at) ? y(m.get(at)) : null), values: maps.map(m => m.has(at) ? num(m.get(at)) + unit : '—')}));
  const panel = (list, i) => {
    const color = VS.colors[i], points = list.map(q => `${x(q[0])},${y(q[1])}`).join(' ');
    const average = list.length ? list.reduce((sum, q) => sum + q[1], 0) / list.length : null;
    return `<div class="panel" style="border-top-color:${color}"><div class="panelHead"><span class="who" style="background:${color}">${names[i]}</span>
      <span class="peak"><small>最大</small> ${peaks[i] == null ? '—' : num(peaks[i])}<small>${peaks[i] == null ? '' : unit}</small></span>
      <span class="muted">${average == null ? '' : `平均 ${num(average)}${unit}`}　${subs[i]}</span></div>
      <div class="plot"><svg viewBox="0 0 ${VS.width} ${VS.height}" role="img" aria-label="${esc(title)} ${names[i]}">
      ${[0, .25, .5, .75, 1].map(f => `<line x1="${VS.left}" x2="${VS.right}" y1="${y(top * f)}" y2="${y(top * f)}" stroke="#e8ecf0"/>
        <text x="${VS.left - 8}" y="${y(top * f) + 4}" text-anchor="end" font-size="13" fill="#52606d">${num(top * f)}</text>
        <text x="${x(right * f)}" y="${VS.bottom + 20}" text-anchor="middle" font-size="13" fill="#52606d">${num(right * f)}${xUnit}</text>`).join('')}
      ${goal ? `<line x1="${VS.left}" x2="${VS.right}" y1="${y(goal)}" y2="${y(goal)}" stroke="#8a4b00" stroke-width="1.5" stroke-dasharray="6 4"/>` : ''}
      ${list.length ? `<polygon fill="${color}" opacity="0.13" points="${x(list[0][0])},${VS.bottom} ${points} ${x(list.at(-1)[0])},${VS.bottom}"/>
        <polyline fill="none" stroke="${color}" stroke-width="2.5" stroke-linejoin="round" stroke-linecap="round" points="${points}"/>
        ${list.length <= 30 ? list.map(q => `<circle cx="${x(q[0])}" cy="${y(q[1])}" r="4" fill="#fff" stroke="${color}" stroke-width="2"/>`).join('') : ''}`
        : `<text x="${(VS.left + VS.right) / 2}" y="${VS.bottom / 2}" text-anchor="middle" font-size="14" fill="#52606d">記録がありません</text>`}
      <g class="cursor" hidden><line y1="${VS.top}" y2="${VS.bottom}"/><circle r="5" fill="${color}"/></g>
      </svg></div></div>`;
  };
  return `<section class="vchart" data-hover="${esc(JSON.stringify(hover))}" data-names="${esc(JSON.stringify(names))}">
    <div class="vhead"><h2>${title}</h2>${badge}</div>
    ${goal ? `<p class="chart-count">破線は目標の ${num(goal)}${unit} です。</p>` : ''}
    <div class="duo">${series.map(panel).join('')}</div></section>`;
}

function versus(title, r, base, key, unit, scale, names, goal, lower) {
  return duel(title, [byUsers(base, key, scale), byUsers(r, key, scale)], {unit, xUnit: '人', names, goal, lower});
}

/* 監視 Pod の値を、経過時間で比べる。左右で同じ区切りにして、区切りの中の最大値を出す */
function resourceVersus(r, base, names) {
  const reports = [base, r];
  const names2 = [...new Set(reports.flatMap(p => (p.monitors || []).map(m => m.name)))];
  const end = Math.max(0, ...reports.flatMap(p => (p.monitors || []).flatMap(m => m.samples.map(s => s.second))));
  if (!names2.length || !end) return '<section style="margin-top:24px"><h2>リソースの比較</h2><p class="muted">監視Podの記録がないため、CPU やメモリは比べられません。テスト実行で監視するPodを選ぶと表示します。</p></section>';
  const width = Math.max(1, Math.ceil(end / 100));
  const series = (monitor, key) => {
    const buckets = new Map();
    (monitor?.samples || []).forEach(s => {
      if (s[key] == null) return;
      const at = Math.floor(s.second / width) * width;
      buckets.set(at, Math.max(buckets.get(at) ?? 0, s[key]));
    });
    return [...buckets].sort((a, b) => a[0] - b[0]);
  };
  return names2.map(name => {
    const found = reports.map(p => (p.monitors || []).find(m => m.name === name));
    const limit = key => found.map(m => m?.[key] == null ? '' : `上限の ${num(m[key])}%`);
    const charts = [['CPU使用量', 'cpuMilli', 'm', limit('cpuMax')], ['メモリ使用量', 'memoryMiB', 'MiB', limit('memoryMax')],
      ['ヒープ使用量', 'heapMiB', 'MiB'], ['GC停止の割合', 'gcPercent', '%']]
      .map(([label, key, unit, subs]) => duel(label, found.map(m => series(m, key)), {unit, xUnit: '秒', names, subs}))
      .join('');
    return charts ? `<h2 class="resourceName">リソース：${esc(name)}</h2>${charts}` : '';
  }).join('');
}

function bindVersus(root) {
  root.querySelectorAll('.vchart').forEach(section => {
    const points = JSON.parse(section.dataset.hover), names = JSON.parse(section.dataset.names);
    const plots = [...section.querySelectorAll('.plot')];
    plots.forEach(plot => plot.insertAdjacentHTML('beforeend', '<div class="tip-box" hidden></div>'));
    const hide = () => plots.forEach(plot => {
      plot.querySelector('.cursor').setAttribute('hidden', '');
      plot.querySelector('.tip-box').hidden = true;
    });
    // 片方を指すと、左右の同じ位置に印を出す
    plots.forEach(plot => {
      const svg = plot.querySelector('svg'), tip = plot.querySelector('.tip-box');
      svg.onpointerleave = hide;
      svg.onpointermove = svg.onpointerdown = e => {
        const rect = svg.getBoundingClientRect(), at = (e.clientX - rect.left) / rect.width * VS.width;
        const p = points.reduce((a, b) => Math.abs(b.x - at) < Math.abs(a.x - at) ? b : a);
        hide();
        plots.forEach((other, i) => {
          const cursor = other.querySelector('.cursor'), line = cursor.querySelector('line'), dot = cursor.querySelector('circle');
          cursor.removeAttribute('hidden');
          line.setAttribute('x1', p.x);
          line.setAttribute('x2', p.x);
          dot.style.display = p.ys[i] == null ? 'none' : '';
          dot.setAttribute('cx', p.x);
          dot.setAttribute('cy', p.ys[i] ?? 0);
        });
        tip.hidden = false;
        tip.innerHTML = `<strong>${p.label}</strong>${p.values.map((v, i) => `<div><i style="background:${VS.colors[i]}"></i><span>${names[i]} : </span><b>${v}</b></div>`).join('')}`;
        const px = p.x / VS.width * rect.width;
        tip.style.left = (p.x > VS.width / 2 ? px - tip.offsetWidth - 12 : px + 12) + 'px';
        tip.style.top = Math.max(0, Math.min(e.clientY - rect.top + 8, rect.height - tip.offsetHeight)) + 'px';
      };
    });
  });
}

/* 差の値を大きく出し、増減の向きと大きさを棒で示す。棒は 20% で端まで伸びる */
function diffCell(text, before, diff, state) {
  const pct = before ? diff / before * 100 : null;
  const width = pct == null ? 0 : Math.min(Math.abs(pct), 20) / 20 * 50;
  return `<span class="diff ${state || 'same'}"><b>${text}</b>${pct == null ? '' : `<small>${pct > 0 ? '+' : ''}${num(pct)}%</small>`}
    <span class="dbar" aria-hidden="true"><i style="${diff < 0 ? 'right' : 'left'}:50%;width:${width}%"></i></span></span>`;
}
const stateMark = {worse: '<span class="mark worse">▼ 悪化</span>', better: '<span class="mark better">▲ 改善</span>', same: '<span class="mark same">変化なし</span>'};

/* リクエストごとの比較。同じ名前が複数あれば、出てきた順に対応させる。遅くなった順に並べる */
function stepChanges(r, base, names) {
  const n = percentileOf(r.config) === 90 && [...r.steps, ...base.steps].every(s => s.p90Ms != null) ? 90 : 95;
  const key = `p${n}Ms`;
  const keyed = report => {
    const seen = new Map();
    return new Map(report.steps.map(s => {
      const i = seen.get(s.name) || 0;
      seen.set(s.name, i + 1);
      return [`${s.name}\u0000${i}`, s];
    }));
  };
  const before = keyed(base), now = keyed(r);
  const rows = [...new Set([...before.keys(), ...now.keys()])].map(k => {
    const b = before.get(k), a = now.get(k), name = k.split('\u0000')[0];
    if (!b?.requests || !a?.requests) return {name, b, a, diff: null, state: null};
    const diff = a[key] - b[key], limit = Math.max(50, b[key] * TOLERANCE);
    const errors = a.errorPercent - b.errorPercent;
    return {name, b, a, diff, state: diff > limit || errors > 1 ? 'worse' : -diff > limit || -errors > 1 ? 'better' : 'same'};
  }).sort((x, y) => (y.diff ?? -Infinity) - (x.diff ?? -Infinity));
  if (!rows.length) return '';
  const time = s => s?.requests ? sec(s[key]) + '秒' : '—';
  const error = s => s?.requests ? num(s.errorPercent) + '%' : '—';
  const worse = rows.filter(x => x.state === 'worse').length;
  return `<section style="margin-top:24px"><h2>リクエスト別の比較</h2><p class="chart-count">${worse ? `悪化したリクエストが ${worse}件あります。` : '悪化したリクエストはありません。'}遅くなった順に並べています。</p>
    ${table(['リクエスト', `p${n} ${names[0]}`, `p${n} ${names[1]}`, '差', `エラー率 ${names[0]} → ${names[1]}`, '判定'], rows.map(x => [esc(x.name), time(x.b), time(x.a),
      x.diff == null ? '—' : diffCell(Math.abs(x.diff) < 5 ? '0.00秒' : (x.diff > 0 ? '+' : '') + sec(x.diff) + '秒', x.b[key], x.diff, x.state), `${error(x.b)} → ${error(x.a)}`,
      x.state ? stateMark[x.state] : x.a?.requests ? `${names[1]}のみ` : x.b?.requests ? `${names[0]}のみ` : '—']))}
    <p class="muted">テスト全体の値です。試した人数が違うと、差が出ることがあります。</p></section>`;
}

function compareHtml(r, base, rows, names = ['前回', '今回']) {
  const a = r.config, b = base.config;
  const differs = ['startUsers', 'maxUsers', 'stepSeconds', 'seed', 'goalP95Seconds', 'maxErrorPercent'].some(k => a[k] !== b[k]) || percentileOf(a) !== percentileOf(b);
  return `<section><h2>${names[0] === '前回' ? '前回との比較' : '比較の結果'}</h2>
    <p class="muted">${names[0]}: ${esc(reportName(base))}（${esc(new Date(base.startedAt).toLocaleString('ja-JP'))}）${names[0] === '前回' ? '' : `、${names[1]}: ${esc(reportName(r))}（${esc(new Date(r.startedAt).toLocaleString('ja-JP'))}）`}。10% を超える差を「悪化」「改善」とします。${differs
      ? '<span class="ng">試験の条件が違うため、差は条件の違いによる可能性があります。</span>' : ''}</p>
    ${table(['項目', names[0], names[1], '差', '判定'], rows.map(c => [c.label, num(c.before) + c.unit, num(c.now) + c.unit,
      diffCell((c.diff > 0 ? '+' : '') + num(c.diff) + c.unit, c.before, c.diff, c.state), stateMark[c.state]]))}
    <p class="muted">1回ずつの比較には測定の揺れが含まれます。悪化が出たら、同じ条件でもう一度実行して確かめてください。</p></section>
    ${stepChanges(r, base, names)}
    ${versus(`人数ごとの p${comparedPercentile(r, base)} 応答時間（秒）`, r, base, `p${comparedPercentile(r, base)}Ms`, '秒', 1000, names, [r, base].some(x => x.stages.some(s => s.displayJudged)) ? null : r.config.goalP95Seconds, true)}
    ${versus('人数ごとの処理件数（件/秒）', r, base, 'rps', '件/秒', 1, names, null, false)}
    ${resourceVersus(r, base, names)}`;
}

function reportHtml(r, actions = '', base = null) {
  const rows = base ? changes(r, base) : [];
  const worse = rows.filter(c => c.state === 'worse').length;
  const c = r.config, t = r.total;
  const pn = percentileOf(c), pk = `p${pn}Ms`;
  const requests = t ? t.requests : r.steps.reduce((n, s) => n + s.requests, 0);
  const failed = t ? t.errors : null;
  const errorPercent = t ? t.errorPercent : null;
  const card = (label, value, note) => `<div><div class="muted">${label}</div><div class="big" style="--em:${textEm(value)}">${value}</div><div class="muted">${note}</div></div>`;
  const total = clock(r.durationSeconds);
  const cell = (ms, goal) => ms == null ? '—' : `<span class="${grade(ms, goal || c.goalP95Seconds)}">${sec(ms)}</span>`;
  const growth = memoryGrowth(r);
  // 表示時間を十分な回数測れた負荷レベルがあるテストは、画面を開くステップを表示時間で判定している
  const byDisplay = r.stages.some(s => s.displayJudged);
  // 画面の表示時間は、測ったテストだけ、応答時間の中央値と p9X の隣に並べる
  const shown = (s, i) => r.render?.steps.find(x => x.step == null ? x.name === s.name : x.step === i);
  const displayCells = (s, i) => {
    if (!r.render) return [];
    const d = shown(s, i), p9x = d?.[`p${pn}DisplayMs`];
    const mark = d && d.samples < MIN_SAMPLES ? ' ' + reference : '';
    return [sec(d?.displayMs) + mark, (byDisplay && d && !mark ? cell(p9x, s.goalSeconds) : sec(p9x)) + mark];
  };
  // 応答時間に合否の色を付けるのは、応答時間で判定したステップだけ
  const response = (s, i, p) => {
    const ms = s[`p${p}Ms`];
    return pn === p && !(byDisplay && (i < 0 || shown(s, i)?.samples >= MIN_SAMPLES)) ? cell(ms, s.goalSeconds) : sec(ms);
  };
  const statRow = (s, i) => [esc(s.name), num(s.requests), sec(s.avgMs), sec(s.minMs), sec(s.p50Ms), response(s, i, 90), response(s, i, 95), sec(s.p99Ms), sec(s.maxMs), ...displayCells(s, i), s.goalSeconds ? s.goalSeconds : c.goalP95Seconds,
    `<span class="${s.errorPercent < c.maxErrorPercent ? '' : 'bad'}">${s.errorPercent}%</span>`, num(s.rps)];
  const points = r.series.map(p => ({...p, errorRps: p.rps * p.errorPercent / 100}));
  const statuses = Object.entries(r.statuses || {}).sort();
  const tabs = [['summary', 'サマリー'], ...(base ? [['compare', '比較']] : []), ['requests', 'リクエスト別'], ['stages', '負荷レベルごと'], ...(window.gangiFeatures.lossEstimate ? [['loss', '機会損失']] : []), ...(r.monitors.length ? [['pods', '評価判定']] : []), ['errors', 'エラー']];
  const pane = (id, html) => `<div class="pane" data-pane="${id}" ${id === 'summary' ? '' : 'hidden'}>${html}</div>`;
  // 応答時間の超過は、エラー率とは別に数える
  const slow = Math.min(...r.stages.filter(s => (s.displayJudged ? s.displayMs : s[pk]) > c.goalP95Seconds * 1000).map(s => s.users), Infinity);
  return `<div class="report-head"><div><h1>負荷レポート ${c.scheduled ? '<span class="byTimer">定期実行</span>' : ''}</h1><div>${esc(reportName(r))}　${esc(r.baseUrl)}</div></div>
      <span class="verdict ${r.passed ? 'pass' : 'fail'}">${r.passed ? '✓ 合格' : '✕ 不合格'}　目標 ${c.targetUsers}人</span></div>
    ${actions ? `<div class="actions" style="margin:0">${actions}</div>` : ''}
    ${worse ? `<div class="alert">▼ 比較対象より悪化した項目が ${worse}件あります。「比較」を確認してください。</div>` : ''}
    ${(r.products || []).some(p => !p.passed) ? '<div class="alert mesh">▲ データの到達目標（SLO）を満たしていません。「サマリー」を確認してください。</div>' : ''}
    ${(r.productChecks || []).some(p => p.verdict === 'fail') ? '<div class="alert mesh">▲ 不合格のデータプロダクトがあります。「サマリー」を確認してください。</div>' : ''}
    ${(r.watches || []).some(w => w.degraded) ? '<div class="alert mesh">▲ 他ドメインに影響が出ています。「サマリー」を確認してください。</div>' : ''}
    ${lagList(r).some(l => !l.passed) ? '<div class="alert mesh">▲ コンシューマーラグが上限を超えたか、取得できませんでした。</div>' : ''}
    ${(r.products || []).length || (r.productChecks || []).length || (r.watches || []).length || lagList(r).length ? '<p class="muted mesh-off">データメッシュの項目は表示していません（「設定」で切り替えます）。合否は、実行したときの結果のままです。</p>' : ''}
    ${(r.disks || []).some(d => !d.passed) ? '<div class="alert">▲ ディスクの使用率が上限を超えたか、取得できませんでした。</div>' : ''}
    ${growth.map(g => `<div class="alert">▲ ${esc(g)}</div>`).join('')}
    <div class="kpis">
      ${kpi('最大ユーザー数', Math.max(0, ...r.series.map(p => p.users)), '人', '', r.series.map(p => p.users))}
      ${kpi('総リクエスト', num(requests), '件', '', cumulative(r.series, p => p.rps))}
      ${r.pageViews == null ? '' : kpi('ページビュー', num(r.pageViews), '件', '', cumulative(r.series, p => p.pv))}
      ${kpi('平均処理件数', num(t ? t.rps : null), '件/秒', '', r.series.map(p => p.rps))}
      ${kpi('失敗', failed == null ? '—' : num(failed), failed == null ? '' : `件（${errorPercent}%）`, failed == null ? '' : errorPercent < c.maxErrorPercent ? 'good' : 'bad', points.map(p => p.errorRps))}
      ${kpi('平均応答時間', sec(t?.avgMs), '秒', '', r.series.map(p => p.avgMs))}
      ${kpi(`p${pn} 応答時間`, sec(t?.[pk]), '秒', !byDisplay && t?.[pk] != null ? (t[pk] <= c.goalP95Seconds * 1000 ? 'good' : 'bad') : '', r.series.map(p => p[pk]))}
    </div>
    <div class="tabs" role="tablist">${tabs.map(([id, label]) => `<button type="button" role="tab" data-tab="${id}" aria-selected="${id === 'summary'}">${label}</button>`).join('')}</div>
    ${pane('summary', `<section><h2>判定</h2><p class="muted">判定は負荷レベル（同じ人数で流した区間）ごとに行います。上の数値は、超過した区間も含むテスト全体の値です。</p><div class="grid">
        ${comfortCard(r, card)}
        ${card('処理能力の上限', r.peakRps + '件/秒', r.peakRpsUsers + '人のときが最大')}
        ${card(byDisplay ? '表示時間が目標を超える人数' : '応答時間が目標を超える人数', slow < Infinity ? slow + '人' : '到達せず', `${byDisplay ? '表示時間の ' : ''}p${pn} が ${c.goalP95Seconds}秒を超えた最小の人数`)}
        ${card('エラーが出始める人数', r.breakUsers ? r.breakUsers + '人' : '到達せず', `エラー率が ${c.maxErrorPercent}% 以上になった人数`)}</div>
        <p class="muted">${r.limit ? 'このシナリオ、データ量、Pod構成での値です。' : c.mode === 'spike' ? '急増の前、最中、後の3つの区間で判定した値です。' : '段階増加で試した人数から求めた評価値です。'}負荷をかける側の最大CPUは ${r.generatorCpuPercent}% です。
        ${r.generatorCpuPercent > 80 || r.monitors.some(m => m.role === 'load' && (m.cpuMax >= 80 || m.memoryMax >= 90)) ? '<span class="ng">負荷をかける側に余裕がないため、結果は参考値です。</span>' : ''}</p></section>
      ${networkCheck(r)}
      ${watchResults(r)}
      ${productChecks(r)}
      ${diskResults(r)}
      ${loadCharts(points, {goal: byDisplay ? null : c.goalP95Seconds, pk, pn, requests, failed, pageViews: r.pageViews, runs: (r.scenarios || []).reduce((n, s) => n + s.runs, 0)})}
      ${scenarioResults(r)}
      ${monitorResults(r)}
      ${trendResults(r)}
      ${productResults(r)}
      ${lagResults(r)}
      <section><h2>実行の条件</h2>${table(['項目', '内容'], [
        ['開始', esc(new Date(r.startedAt).toLocaleString('ja-JP'))], ['所要時間', total], ['終了理由', esc(r.stopReason)],
        ['増やし方', c.mode === 'spike' ? `スパイク（${c.startUsers}人で${c.stepSeconds}秒 → ${c.maxUsers}人で${c.soakSeconds}秒 → ${c.startUsers}人で${c.stepSeconds}秒）` : c.mode === 'limit' ? `限界探索（${c.startUsers}〜${c.maxUsers}人）` : `${c.startUsers}人から${c.maxUsers}人まで、${c.minIncrement}〜${c.maxIncrement}人ずつ ${c.stepSeconds}秒ごと`],
        ...(c.maxSeconds ? [['完了時間の指定', clock(c.maxSeconds) + ' 以内']] : []),
        ['シンキング時間', c.thinking === false ? '入れない' : '入れる'],
        ['合格の基準', `${byDisplay ? '画面を開くステップは表示時間、それ以外は応答時間の ' : ''}p${pn} が ${r.steps.some(s => s.goalSeconds) ? 'ステップごとの目標（「リクエスト別」に表示）' : c.goalP95Seconds + '秒'}以下、エラー率が ${c.maxErrorPercent}% 未満`]])}</section>`)}
    ${base ? pane('compare', compareHtml(r, base, rows, ['比較対象', 'このレポート'])) : ''}
    ${pane('requests', `<section><h2>リクエスト別の統計（秒）</h2>
        ${t ? requestTable(!!r.render, pn, [...r.steps.map(statRow), statRow(t, -1)])
          : table(['ステップ', 'リクエスト', '平均', 'p95', 'エラー率'], r.steps.map(s => [esc(s.name), s.requests, sec(s.avgMs), sec(s.p95Ms), s.errorPercent + '%']))}
        <p class="muted">準備の時間も含む全体の値です。${byDisplay ? `画面を開くリクエストは表示の p${pn}、それ以外はレスポンスの p${pn} で判定し、緑は目標内、オレンジは超過が${window.gangiFeatures.missPercent}%未満、赤は${window.gangiFeatures.missPercent}%以上の超過です。` : `p${pn} の緑は目標内、オレンジは超過が${window.gangiFeatures.missPercent}%未満、赤は${window.gangiFeatures.missPercent}%以上の超過です。`}${r.render ? '「表示」はブラウザで画面の表示が完了するまでの時間で、画面を開かないリクエストは「—」です。' : ''}</p></section>
        ${renderResults(r)}`)}
    ${pane('stages', `<section><h2>負荷レベルごとの結果</h2>${table([...(r.limit || c.mode === 'spike' ? ['区分'] : []), 'ユーザー', '秒', 'リクエスト', '件/秒', '平均', `p${pn}`, ...(r.render ? [`表示 p${pn}`] : []), 'エラー率', '判定'], r.stages.map(s => [
        ...(r.limit || c.mode === 'spike' ? [esc(s.phase)] : []), s.users + '人', Math.round(s.seconds), num(s.requests) + (s.unanswered ? `<div class="muted">未返答 ${num(s.unanswered)}件</div>` : ''), s.rps, sec(s.avgMs) + '秒', s.displayJudged ? sec(s[pk]) + '秒' : `<span class="${grade(s[pk], c.goalP95Seconds)}">${sec(s[pk])}秒</span>`,
        ...(r.render ? [s.displayMs == null ? '<span class="muted">未測定</span>' : s.displayJudged ? `<span class="${grade(s.displayMs, c.goalP95Seconds)}">${sec(s.displayMs)}秒</span>` : sec(s.displayMs) + '秒 ' + reference] : []),
        s.unanswered >= s.requests ? '—' : s.errorPercent + '%', s.ok ? '<span class="good">目標内</span>' : `<span class="bad">▲ 超過</span>${s.over ? `<div class="muted">${esc(s.over)}</div>` : ''}`]))}</section>`)}
    ${r.monitors.length ? pane('pods', `<section><h2>限界の原因</h2><p>${esc(r.cause)}</p>
        ${r.durationSeconds < 120 ? '<p class="muted">監視値の更新は数十秒おきのため、短いテストでは負荷が値に反映されないことがあります。</p>' : ''}
        ${monitorTable(r)}</section>
        ${usageCharts(r.monitors)}
        ${jvmResults(r.monitors)}`) : ''}
    ${window.gangiFeatures.lossEstimate ? pane('loss', '') : ''}
    ${pane('errors', `<section><h2>HTTPステータスの内訳</h2>${statuses.length ? table(['ステータス', '件数', '割合'], statuses.map(([k, v]) => [statusBadge(parseInt(k, 10), esc(k)), num(v), num(100 * v / requests) + '%'])) : '<p class="muted">このレポートには記録がありません。</p>'}</section>
      <section><h2>エラーの内容</h2>${Object.keys(r.errors).length ? table(['内容', '件数'], Object.entries(r.errors).map(([k, v]) => [esc(k), v])) : '<p class="muted">エラーはありません。</p>'}</section>`)}`;
}

/* リクエスト別の表。表示時間を測ったテストは、見出しを「レスポンス」と「表示」の2段にする。最後の行は「全体」 */
function requestTable(rendered, pn, rows) {
  const th = (label, more = '') => `<th scope="col"${more}>${label}</th>`;
  const both = rendered ? ' rowspan="2"' : '';
  const response = ['平均', '最小', '中央値', 'p90', 'p95', 'p99', '最大'];
  const lead = th('リクエスト', both) + th('件数', both);
  const tail = th('目標', rendered ? both + ' class="edge"' : both) + th('エラー率', both) + th('件/秒', both);
  const head = rendered
    ? `<tr>${lead}<th scope="colgroup" colspan="${response.length}" class="group">レスポンス</th><th scope="colgroup" colspan="2" class="group">表示（描画含む）</th>${tail}</tr>
      <tr>${response.map((h, i) => th(h, i ? '' : ' class="edge"')).join('')}${th('中央値', ' class="edge"')}${th(`p${pn}`)}</tr>`
    : `<tr>${lead}${response.map(h => th(h)).join('')}${tail}</tr>`;
  return `<div class="scroll with-total"><table><thead>${head}</thead>
    <tbody>${rows.map(r => `<tr>${r.map(c => `<td>${c}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`;
}

/* 混ぜて実行したシナリオの、実行割合と結果 */
function scenarioResults(r) {
  const list = r.scenarios || [];
  if (!list.length) return '';
  const total = list.reduce((n, s) => n + s.runs, 0);
  const share = v => total ? Math.round(1000 * v / total) / 10 : 0;
  return `<section><h2>シナリオの結果割合</h2>${table(['シナリオ', '指定した割合', '実行回数', '実際の割合', '成功', '失敗', '成功率'], list.map(s => [
    esc(s.name), s.weight + '%', num(s.runs),
    `<span class="share-cell"><span class="bar" aria-hidden="true"><span style="width:${share(s.runs)}%"></span></span>${share(s.runs)}%</span>`,
    `<span class="good">${num(s.runs - s.failed)}</span>`, s.failed ? `<span class="bad">${num(s.failed)}</span>` : '0',
    s.runs ? Math.round(1000 * (s.runs - s.failed) / s.runs) / 10 + '%' : '—']))}
    <p class="muted">実行回数は、シナリオを最後まで実行したか、失敗で打ち切った回数です。テスト終了の時点で途中だった分は含みません。</p></section>`;
}

/* 表示時間がこの回数より少なければ参考値（サーバーの RenderMonitor.MIN_SAMPLES と合わせる） */
const MIN_SAMPLES = 20;
const reference = '<span class="muted">（参考値）</span>';

/* 目標（秒）との比較。超過が設定の割合未満はオレンジ、以上は赤（背景も同じ系統の色にする） */
const grade = (ms, goal) => ms <= goal * 1000 ? 'good' : ms < goal * 10 * (100 + window.gangiFeatures.missPercent) ? 'miss-low' : 'miss-high';

/* 記録用ブラウザで測った、画面の表示時間。参考値で、合否には使わない */
function renderResults(r) {
  const render = r.render;
  if (!render) return '';
  const ms = v => v == null ? '—' : `${Math.round(v).toLocaleString()} ms`;
  const pn = percentileOf(r.config);
  const goalOf = s => (s.step == null ? r.steps.find(x => x.name === s.name) : r.steps[s.step])?.goalSeconds || r.config.goalP95Seconds;
  const judged = s => s[`p${pn}DisplayMs`] == null ? '—' : `<strong class="${grade(s[`p${pn}DisplayMs`], goalOf(s))}">${ms(s[`p${pn}DisplayMs`])}</strong>`;
  const after = s => {
    const gap = Math.max(0, s.displayMs - s.responseMs);
    return gap >= window.gangiFeatures.renderGapMillis ? `<span class="bad">${ms(gap)}</span>` : ms(gap);
  };
  const body = render.steps.length
    ? table(['ステップ', '測った回数', '応答の受信', '最初の描画', '表示の完了', `表示の完了 p${percentileOf(r.config)}`, 'JavaScript の実行', '受信から表示まで'], render.steps.map(s =>
      [esc(s.name), s.samples + (s.samples < MIN_SAMPLES ? ' ' + reference : ''), ms(s.responseMs), ms(s.fcpMs), ms(s.displayMs), judged(s), ms(s.scriptMs), after(s)]))
      + `<p class="muted">下の表は、全ステップの画面を人数ごとにまとめたものです。件数の合計 ${render.levels.reduce((n, l) => n + l.samples, 0)} は、上の表の「測った回数」の合計です。</p>`
      + table(['仮想ユーザー数', '画面の件数（全ステップ）', '表示の完了', 'JavaScript の実行'], render.levels.map(l => [l.users, l.samples + (l.samples / render.steps.length < MIN_SAMPLES ? ' ' + reference : ''), ms(l.displayMs), ms(l.scriptMs)]))
    : '<p class="muted">測定できた画面がありません。</p>';
  return `<section><h2>画面の表示時間の内訳（参考）</h2>
    <p class="muted">負荷の間に、記録用ブラウザでシナリオを通しで ${render.runs} 回実行して測った中央値です（キャッシュの無い状態。失敗 ${render.failedRuns} 回）。${r.stages.some(s => s.displayJudged) ? '合否は表示の完了の時間で判定しています。' : '測った回数が足りないため、合否は応答時間で判定しています。'}1つのステップ・人数で ${MIN_SAMPLES} 回未満の値は参考値です。</p>
    ${render.error ? `<p class="ng">${esc(render.error)}</p>` : ''}${body}</section>`;
}

/* データプロダクトごとの到達の結果と SLO の判定 */
function productResults(r) {
  const list = r.products || [];
  if (!list.length) return '';
  const judged = (value, ok) => `<span class="${ok ? 'good' : 'bad'}">${value}</span>`;
  return `<section class="mesh"><h2>データの到達目標（SLO）</h2><p class="muted">送ったデータが、時間内に漏れなく届いたかを判定します。</p>${table(['データプロダクト', '判定', `到達時間 p${list[0].percentile || 95}`, '到達時間 p50 / 最大', '到達 / 確認', '欠落', '重複'], list.map(p => [
    esc(p.name), p.passed ? '<span class="st st-ok">✓ 達成</span>' : '<span class="st st-ng">✕ 未達</span>',
    p.arrived ? judged(sec(p.valueMs ?? p.p95Ms) + '秒', (p.valueMs ?? p.p95Ms) <= p.sloSeconds * 1000) + `<div class="muted">基準 ${p.sloSeconds}秒</div>` : '—',
    p.arrived ? `${sec(p.p50Ms)}秒 / ${sec(p.maxMs)}秒` : '—', `${num(p.arrived)} / ${num(p.checked)}`,
    judged(`${num(p.lost)}件（${p.lostPercent}%）`, p.lostPercent <= p.maxLostPercent) + `<div class="muted">基準 ${p.maxLostPercent}%</div>`,
    p.noDuplicates ? judged(num(p.duplicates) + '件', !p.duplicates) : num(p.duplicates) + '件']))}
    ${list.filter(p => p.hops.length).map(p => `<h3>データプロダクト（${esc(p.name)}）：地点ごとの到達時間</h3>${table(['地点', '届いた件数', '送信から p50', `送信から p${p.percentile || 95}`, `直前の地点から p${p.percentile || 95}`], p.hops.map(h => [
      esc(h.name), num(h.arrived), h.arrived ? sec(h.p50Ms) + '秒' : '—', h.arrived ? sec(h.valueMs ?? h.p95Ms) + '秒' : '—',
      h.arrived ? ((h.segmentMs ?? h.segmentP95Ms) === Math.max(...p.hops.map(x => x.segmentMs ?? x.segmentP95Ms)) ? `<span class="bad">${sec(h.segmentMs ?? h.segmentP95Ms)}秒（最も遅い区間）</span>` : sec(h.segmentMs ?? h.segmentP95Ms) + '秒') : '—']))}`).join('')}
    ${list.filter(p => p.contract).map(p => `<p><b>データプロダクト（${esc(p.name)}）の契約</b>　${p.violations ? `<span class="st st-ng">✕ 違反 ${num(p.violations)} / ${num(p.validated)}件</span> <span class="muted">${esc(p.samples.join('、'))}</span>` : `<span class="st st-ok">✓ 違反なし（${num(p.validated)}件）</span>`}</p>`).join('')}
    <p class="muted">到達時間は、送信してから確認できるまでの時間です（問い合わせは0.1〜1秒おきのため、その分の誤差があります）。${list.some(p => p.skipped) ? `同時に確認できる数を超えるなどで、${num(list.reduce((n, p) => n + p.skipped, 0))}件は確認していません。` : ''}</p></section>`;
}

/* Quarkus の指標。取得していないレポートには出さない */
function jvmResults(monitors) {
  const list = (monitors || []).filter(m => m.samples.some(s => s.heapMiB != null || s.threads != null));
  if (!list.length) return '';
  const peak = (m, key) => m.samples.reduce((top, s) => s[key] == null ? top : Math.max(top ?? 0, s[key]), null);
  const show = (v, unit) => v == null ? '—' : num(v) + unit;
  // DB の列は、接続プールの指標を出している対象があるときだけ出す
  const pooled = list.filter(m => m.samples.some(s => s.dbActive != null));
  const db = m => pooled.length ? [show(peak(m, 'dbActive'), ''), show(peak(m, 'dbAwaiting'), ''), show(peak(m, 'dbWaitMs'), ' ms')] : [];
  return `<section style="margin-top:24px"><h2>Quarkus の指標（最大）</h2>${table(['対象', 'ヒープ使用量', 'ヒープ使用率', 'GC停止の割合', 'スレッド', 'サーバーの件/秒', 'サーバーの平均応答', ...(pooled.length ? ['DB接続（使用中）', 'DB接続の待ち', 'DB接続の取得時間'] : [])], list.map(m => [
    esc(m.name), show(peak(m, 'heapMiB'), ' MiB'), show(peak(m, 'heapPercent'), '%'), show(peak(m, 'gcPercent'), '%'), show(peak(m, 'threads'), ''),
    show(peak(m, 'serverRps'), ''), show(peak(m, 'serverMs'), ' ms'), ...db(m)]))}
    <p class="muted">テスト中の一番大きい値です。Pod が複数あるとき、ヒープ使用量と件/秒は全 Pod の合計、平均応答は全 Pod の平均、ほかは一番高い Pod の値です。平均応答は対象のサーバーが測った時間で、通信の時間を含みません。${pooled.length ? 'DB 接続の使用中と待ちは全 Pod の合計、取得時間は接続1回あたりの平均です。' : ''}</p></section>${pooled.map(poolCharts).join('')}`;
}
/* DB の接続プールの推移。接続数と、接続を取り出すのにかかった時間を分けて描く */
function poolCharts(m) {
  const p = sample(m.samples);
  const chart = (title, unit, lines) => timeChart(title, p, {unit, lines,
    tips: p.map(q => [clock(q.second), [...lines.map(l => [l.label, q[l.key] == null ? '値なし' : num(q[l.key]) + unit, l.color]),
      ['ユーザー数', q.users + '人', USERS_COLOR]]])});
  return `<h3 class="usageName">${esc(m.name)}</h3><div class="cols timeCharts">
    ${chart('DB の接続数とユーザー数（件）', '件', [{key: 'dbActive', label: '使用中', color: '#257de0', fill: true}, {key: 'dbAwaiting', label: '待ち', color: '#d03b3b'}])}
    ${chart('DB 接続の取得時間とユーザー数（ms）', 'ms', [{key: 'dbWaitMs', label: '取得時間', color: '#f47230', fill: true}])}</div>`;
}

function monitorTable(r) {
  return table(['対象', '役割', 'Pod数（最大）', 'CPU（最大）', 'メモリ（最大）', '再起動', '状態'], r.monitors.map(m => [esc(m.name), roles[m.role], m.podsMax,
    percent(m.cpuMax, Math.max(0, ...m.samples.map(s => s.cpuMilli)), 'm'), percent(m.memoryMax, Math.max(0, ...m.samples.map(s => s.memoryMiB)), 'MiB'), m.restarts + '回', m.error ? `<span class="ng">${esc(m.error)}</span>`
      : m.cpuMax >= 90 || m.memoryMax >= 90 ? '<span class="ng">▲ 逼迫</span>' : m.cpuMax == null || m.memoryMax == null ? '一部判定不可' : '余裕あり']));
}

/* サマリーの監視 Pod。監視対象が無いレポートには出さない */
function monitorResults(r) {
  if (!r.monitors.length) return '';
  return `<section><h2>監視Pod</h2>${monitorTable(r)}</section>
    ${usageCharts(r.monitors)}
    ${jvmResults(r.monitors)}`;
}

/* 負荷をかけていないドメインが、負荷中にどう変わったか */
function watchResults(r) {
  const list = r.watches || [];
  if (!list.length) return '';
  const value = (ms, n) => n ? sec(ms) + '秒' : '—';
  return `<section class="mesh"><h2>他ドメインへの影響</h2>${table(['シナリオ', '対象', '判定', '負荷の前 p95', '負荷中 p95', 'エラー率（前 → 中）', 'SLO'], list.map(w => [
    esc(w.name), esc(w.baseUrl), w.degraded ? '<span class="st st-ng">✕ 影響あり</span>' : '<span class="st st-ok">✓ 影響なし</span>',
    value(w.baselineP95Ms, w.baselineRequests), value(w.loadP95Ms, w.loadRequests), `${w.baselineErrorPercent}% → ${w.loadErrorPercent}%`,
    w.products.length ? w.products.map(p => `${esc(p.name)} ${p.passed ? '✓' : '✕'}`).join('、') : '—']))}</section>`;
}

/* ラグの監視先ごとの結果。以前のレポートは lag に1つだけ持つ */
const lagList = r => r.lags?.length ? r.lags : r.lag ? [r.lag] : [];
const LAG_COLORS = ['#257de0', '#1baf7a', '#d98a00', '#7b4fc9', '#c2477f'];

/* コンシューマーラグの推移と、グループ・トピックごとの値。監視先が複数なら、1つのグラフに線を分けて描く */
function lagResults(r) {
  const lags = lagList(r);
  if (!lags.length) return '';
  const many = lags.length > 1;
  const names = lags.map((l, i) => esc(l.name || (many ? `監視先 ${i + 1}` : '')));
  const failed = lags.map((l, i) => l.stats.length ? '' : `<p class="ng">${names[i] ? names[i] + '：' : ''}ラグを取得できませんでした。${esc(l.error || '')}</p>`).join('');
  if (lags.every(l => !l.stats.length)) return `<section class="mesh"><h2>コンシューマーラグ</h2>${failed}</section>`;
  // 読む時刻は監視先ごとに少しずれるので、3秒ごとにそろえる
  const slots = new Map();
  lags.forEach((l, i) => l.points.forEach(q => {
    const second = Math.round(q.second / 3) * 3;
    const slot = slots.get(second) || slots.set(second, {second}).get(second);
    slot['lag' + i] = Math.max(slot['lag' + i] || 0, q.total);
  }));
  let at = 0;
  const p = sample([...slots.values()].sort((a, b) => a.second - b.second).map(q => {
    while (at + 1 < r.series.length && r.series[at + 1].second <= q.second) at++;
    return {...q, users: r.series[at]?.users || 0};
  }));
  const lines = lags.map((l, i) => ({key: 'lag' + i, label: names[i] || 'ラグの合計', color: LAG_COLORS[i], fill: !many}));
  // 上限の線は、すべての監視先で同じときだけ引く
  const limit = lags.every(l => l.maxLag === lags[0].maxLag) ? lags[0].maxLag : null;
  const named = names.some(n => n);
  const rows = lags.flatMap((l, i) => l.stats.map(s => [...(named ? [names[i] || '—'] : []), esc(s.group), esc(s.topic), num(s.first), num(s.max), num(s.last),
    l.maxLag == null ? '—' : s.max <= l.maxLag ? '<span class="good">上限内</span>' : `<span class="bad">▲ 上限 ${num(l.maxLag)} を超過</span>`]));
  return `<div class="cols timeCharts mesh">
    ${p.length ? timeChart('コンシューマーラグとユーザー数（件）', p, {gaps: true, unit: '件', floor: 4, goal: limit, goalLabel: '上限', lines,
      tips: p.map(q => [clock(q.second), [...lines.map(l => [l.label, q[l.key] == null ? '値なし' : num(q[l.key]) + '件', l.color]), ['ユーザー数', q.users + '人', USERS_COLOR]]])}) : ''}
    <section><h2>コンシューマーラグの内訳</h2>${failed}${table([...(named ? ['監視先'] : []), 'グループ', 'トピック', '開始', '最大', '終了時', '判定'], rows)}</section></div>`;
}

/* データプロダクトの表を読んで評価した結果（Trino） */
function productChecks(r) {
  const list = r.productChecks || [];
  if (!list.length) return '';
  const count = v => list.filter(p => p.verdict === v).length;
  const badge = {pass: '<span class="st st-ok">✓ 合格</span>', fail: '<span class="st st-ng">✕ 不合格</span>', unknown: '<span class="st st-other">評価できない</span>'};
  const n = v => v == null ? '—' : num(v);
  return `<section class="mesh" style="margin-top:24px"><h2>データプロダクトの評価</h2>
    <p>${list.length}個中、合格 ${count('pass')}個、不合格 ${count('fail')}個、評価できない ${count('unknown')}個</p>
    ${table(['データプロダクト', '判定', '増えた件数', '遅れの最大 / 基準', '重複', '欠落 / 送った注文', '理由'], list.map(p => [
      `${esc(p.name)}<div class="muted">${esc(p.table)}</div>`, badge[p.verdict], n(p.rows),
      p.delaySeconds == null ? '—' : `${p.delaySeconds}秒 / ${p.maxDelaySeconds}秒`, n(p.duplicates),
      p.lost == null ? '—' : `${num(p.lost)} / ${num(p.sent)}`, esc(p.note || '')]))}
    <p class="muted">件数と重複は、テストを始めてからの行が対象です。テスト以外の書き込みも含まれます。遅れは、負荷の間に一番新しい行が何秒前だったかの最大です。</p></section>`;
}

/* PVC の使用率と、ディスクの読み書き量（Prometheus） */
function diskResults(r) {
  const list = r.disks || [];
  const rate = v => (v / 1048576).toFixed(2);
  return list.map(d => `<section style="margin-top:24px"><h2>ディスク：${esc(d.name)}（${esc(d.namespace)}）</h2>
    ${d.error ? `<p class="ng">${esc(d.error)}</p>` : ''}
    ${d.volumes.length ? table(['PVC', '開始', '最大', '直近', '判定'], d.volumes.map(v => [esc(v.claim), v.firstPercent + '%', v.maxPercent + '%', v.lastPercent + '%',
      d.maxUsedPercent == null ? '—' : v.maxPercent <= d.maxUsedPercent ? '<span class="good">上限内</span>' : `<span class="bad">▲ 上限 ${d.maxUsedPercent}% を超過</span>`])) : ''}
    ${d.io.length ? table(['Pod', '読み込み 平均 / 最大（MiB/秒）', '書き込み 平均 / 最大（MiB/秒）'], d.io.map(p => [esc(p.pod), `${rate(p.readAvg)} / ${rate(p.readMax)}`, `${rate(p.writeAvg)} / ${rate(p.writeMax)}`])) : ''}
    ${!d.volumes.length && !d.io.length && !d.error ? '<p class="muted">値の取得を待っています。</p>' : ''}</section>`).join('');
}

/* 監視の値の推移から見た判断と、PVC などの上限までの予測 */
const TREND_LEVEL = {warn: ['st-ng', '▲ 注意'], watch: ['st-other', '観察'], ok: ['st-ok', '✓ 問題なし'], unknown: ['st-other', '判定できない']};

function trendChart(t) {
  if (t.points.length < 2) return '';
  const last = t.points.at(-1);
  // 予測は、実測の3倍の時間までを描く
  const reach = t.minutesToLimit > 0 ? last.second + t.minutesToLimit * 60 : null;
  const end = Math.max(1, reach == null ? last.second : Math.min(reach, Math.max(last.second * 3, 60)));
  const future = reach == null ? null : {second: end, value: last.value + (t.limit - last.value) * (end - last.second) / (reach - last.second)};
  const values = [...t.points.map(p => p.value), ...(t.limit == null ? [] : [t.limit])];
  const low = Math.max(0, Math.min(...values) * .9), high = Math.max(...values) * 1.1 || 1;
  const x = s => 46 + 574 * s / end, y = v => 150 - 130 * (v - low) / (high - low || 1);
  return `<section><h2>${esc(t.target)}の推移${future ? 'と予測' : ''}（${esc(t.unit)}）</h2>
    <div class="legend"><span><i style="background:#2a78d6"></i>実測</span>${future ? '<span><i class="dotted"></i>予測</span>' : ''}${t.limit == null ? '' : `<span><i class="dashed"></i>上限 ${num(t.limit)}%</span>`}</div>
    <svg viewBox="0 0 640 176" role="img" aria-label="${esc(t.target)}: ${esc(t.evidence)}">
      ${[0, .5, 1].map(f => { const v = low + (high - low) * f; return `<line x1="46" x2="620" y1="${y(v)}" y2="${y(v)}" stroke="#e8ecf0"/><text x="38" y="${y(v) + 4}" text-anchor="end" font-size="11" fill="#52606d">${num(v)}</text>`; }).join('')}
      ${t.limit == null ? '' : `<line x1="46" x2="620" y1="${y(t.limit)}" y2="${y(t.limit)}" stroke="#8a4b00" stroke-width="1.5" stroke-dasharray="6 4"/>`}
      <polyline fill="none" stroke="#2a78d6" stroke-width="2" points="${t.points.map(p => `${x(p.second)},${y(p.value)}`).join(' ')}"/>
      ${future ? `<line x1="${x(last.second)}" y1="${y(last.value)}" x2="${x(future.second)}" y2="${y(future.value)}" stroke="#2a78d6" stroke-width="2" stroke-dasharray="2 4"/>` : ''}
      <circle cx="${x(last.second)}" cy="${y(last.value)}" r="4" fill="#2a78d6"/>
      <text x="${x(last.second)}" y="${y(last.value) - 9}" font-size="11" text-anchor="middle" fill="#16212c">${num(last.value)}</text>
      <text x="46" y="170" font-size="11" fill="#52606d">0:00</text><text x="620" y="170" font-size="11" text-anchor="end" fill="#52606d">${clock(Math.round(end))}</text></svg></section>`;
}

function trendResults(r) {
  const list = r.trends || [];
  if (!list.length) return '';
  const order = ['warn', 'watch', 'ok', 'unknown'];
  const sorted = [...list].sort((a, b) => order.indexOf(a.level) - order.indexOf(b.level));
  return `<section><h2>傾向の判断</h2>${table(['対象', '現在', '判定', '根拠', '次の対応'], sorted.map(t => {
    const [tone, label] = TREND_LEVEL[t.level] || TREND_LEVEL.unknown;
    return [esc(t.target), num(t.current) + esc(t.unit), `<span class="st ${tone}">${label}</span><div class="muted">${esc(t.judgement)}</div>`, esc(t.evidence), esc(t.action)];
  }))}<p class="muted">予測は、直近の傾きのまま直線で延ばした目安です。短いテストでは、判定できないことがあります。</p></section>
    ${sorted.filter(t => t.minutesToLimit > 0).slice(0, 3).map(trendChart).join('')}`;
}

/* 負荷をかける側とネットワークが原因でないかの確認。問題がなければ折りたたむ */
function networkCheck(r) {
  const n = r.network;
  if (!n) return '';
  const cpuBusy = r.generatorCpuPercent > 80;
  const failed = n.failures + n.noResponse;
  const compared = n.lowUsers < n.highUsers;
  const measured = n.lowMs != null;
  const bad = cpuBusy || failed > 0 || n.changed || n.slow;
  const time = !measured ? '未測定' : compared ? `${num(n.lowMs)}ms → ${num(n.highMs)}ms` : `${num(n.lowMs)}ms`;
  const mark = (ng, ok) => ng ? '<span class="st st-ng">▲ 要確認</span>' : `<span class="st st-ok">✓ ${ok}</span>`;
  const pk = `p${percentileOf(r.config)}Ms`;
  const at = users => { const v = r.series.filter(p => p.users === users && p[pk] > 0).map(p => p[pk]).sort((a, b) => a - b); return v[Math.floor(v.length / 2)]; };
  const grew = compared && at(n.highUsers) > at(n.lowUsers) * 1.5;
  const reasons = [cpuBusy && '負荷をかける側の CPU に余裕がなく、結果は参考値です。', failed > 0 && '接続の失敗や応答なしがあります。',
    n.changed && '接続時間が伸びています。ネットワークか入口の混雑が考えられます。', n.slow && '接続時間が最初から長く、距離や経路の遅延が考えられます。'].filter(Boolean);
  const summary = bad ? reasons.join('') : !measured ? '接続時間を測れなかったため、ネットワークは確認できていません。'
    : `測定する側とネットワークに問題は見られません。${grew ? '応答時間の増加は相手側によるものと考えられます。' : ''}`;
  const state = bad ? '<span class="st st-ng">▲ 要確認</span>' : measured ? '<span class="st st-ok">✓ 問題なし</span>' : '<span class="st st-other">未確認</span>';
  return `<section><details class="env" ${bad ? 'open' : ''}><summary><h2>測定環境の確認</h2>${state}
      <span class="muted">CPU 最大 ${r.generatorCpuPercent}%、接続時間 ${time}、失敗 ${num(failed)}件</span></summary>
    <p>${summary}</p>
    ${table(['確認項目', '結果', '判定'], [
      ['負荷をかける側の CPU', `最大 ${r.generatorCpuPercent}%`, mark(cpuBusy, '余裕あり')],
      [`接続時間${compared ? `（${n.lowUsers}人 → ${n.highUsers}人）` : ''}`, time, !measured ? '未確認' : mark(n.changed || n.slow, compared ? '変化なし' : '短い')],
      ['接続の失敗・応答なし', `${num(failed)}件`, mark(failed > 0, 'なし')]])}
    ${networkChart(r, pk)}
    <p class="muted">接続先 ${esc(n.targets.join('、'))}。接続時間で分かるのは、相手の入口までです。</p></details></section>`;
}

function networkChart(r, pk) {
  const connect = r.network.points, response = r.series.filter(p => p[pk] > 0);
  if (connect.length < 2 || response.length < 2) return '';
  const end = Math.max(1, connect.at(-1).second, response.at(-1).second);
  const high = Math.max(...connect.map(p => p.value), ...response.map(p => p[pk])) * 1.1;
  const x = s => 52 + 568 * s / end, y = v => 140 - 120 * v / high;
  const line = (list, value, color) => `<polyline fill="none" stroke="${color}" stroke-width="2" points="${list.map(p => `${x(p.second)},${y(value(p))}`).join(' ')}"/>`;
  return `<h3>接続時間と応答時間の比較（ms）</h3>
    <div class="legend"><span><i style="background:#2a78d6"></i>応答時間 ${pk.replace('Ms', '')}</span><span><i style="background:#d9661f"></i>接続時間</span></div>
    <svg viewBox="0 0 640 164" role="img" aria-label="接続時間と応答時間の推移">
      ${[0, .5, 1].map(f => `<line x1="52" x2="620" y1="${y(high * f)}" y2="${y(high * f)}" stroke="#e8ecf0"/><text x="44" y="${y(high * f) + 4}" text-anchor="end" font-size="11" fill="#52606d">${num(high * f)}</text>`).join('')}
      ${line(response, p => p[pk], '#2a78d6')}${line(connect, p => p.value, '#d9661f')}
      <text x="52" y="158" font-size="11" fill="#52606d">0:00</text><text x="620" y="158" font-size="11" text-anchor="end" fill="#52606d">${clock(end)}</text></svg>`;
}

function bindTabs(root) {
  bindCharts(root);
  root.querySelectorAll('[data-tab]').forEach(b => b.onclick = () => {
    root.querySelectorAll('[data-tab]').forEach(o => o.setAttribute('aria-selected', o === b));
    root.querySelectorAll('[data-pane]').forEach(p => p.hidden = p.dataset.pane !== b.dataset.tab);
  });
}
