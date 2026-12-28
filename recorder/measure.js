'use strict';
// 負荷の間に、画面を出さないブラウザで1人分を動かして、画面の表示にかかる時間を測る。
const {chromium} = require('playwright');
const {runStep, judge} = require('./replay');

const LIMIT_MILLIS = 60_000;

/* 画面の最大の要素が描かれた時刻（LCP）は、読み込みの最初から見ていないと取れない */
const observe = () => {
  new PerformanceObserver(list => { window.__gangiLcp = list.getEntries().at(-1)?.startTime; })
    .observe({type: 'largest-contentful-paint', buffered: true});
};

/* Chromium が使った時間（ミリ秒）。script は JavaScript の実行、layout はスタイルの計算と配置 */
async function used(cdp) {
  const {metrics} = await cdp.send('Performance.getMetrics');
  const get = name => (metrics.find(m => m.name === name)?.value || 0) * 1000;
  return {script: get('ScriptDuration'), layout: get('LayoutDuration') + get('RecalcStyleDuration')};
}

async function measure({steps, allowed}) {
  const browser = await chromium.launch();
  const results = [];
  // 固まった画面で、次の測定が止まらないようにする
  const timer = setTimeout(() => browser.close().catch(() => {}), LIMIT_MILLIS);
  try {
    // 毎回新しい context なので、初めて開く人と同じく、キャッシュは無い
    const context = await browser.newContext({locale: 'ja-JP'});
    context.setDefaultTimeout(20_000);
    await context.route('**/*', route => {
      const request = route.request();
      if (request.isNavigationRequest() && !allowed(new URL(request.url()).hostname)) return route.abort();
      return route.continue();
    });
    await context.addInitScript(observe);
    const page = await context.newPage();
    const cdp = await context.newCDPSession(page);
    await cdp.send('Performance.enable');
    const vars = {};
    for (let i = 0; i < steps.length; i++) {
      const before = await used(cdp);
      try {
        const result = await runStep(page, steps[i], vars, true);
        judge(steps[i], result, vars);
        // 画面を開かない通信（API の呼び出しなど）は、表示の時間が無い
        if (!result.page) continue;
        await page.waitForLoadState('load');
        // 読み込みの後に JavaScript が画面を組み立てる分を待つ
        await page.waitForLoadState('networkidle', {timeout: 5000}).catch(() => {});
        const timing = await page.evaluate(() => {
          const n = performance.getEntriesByType('navigation')[0];
          const fcp = performance.getEntriesByName('first-contentful-paint')[0]?.startTime;
          return {response: n.responseEnd, load: n.loadEventEnd, fcp: fcp ?? null, lcp: window.__gangiLcp ?? null};
        });
        const after = await used(cdp);
        // 別のサイトに移ると数え直しになるので、減っていたら今の値を使う
        const spent = key => after[key] >= before[key] ? after[key] - before[key] : after[key];
        results.push({step: i, ok: true, responseMs: timing.response, fcpMs: timing.fcp,
          displayMs: Math.max(timing.load, timing.lcp ?? 0), scriptMs: spent('script'), layoutMs: spent('layout')});
      } catch (e) {
        results.push({step: i, ok: false, error: String(e.message || e).split('\n')[0]});
        break;
      }
    }
  } finally {
    clearTimeout(timer);
    await browser.close().catch(() => {});
  }
  return results;
}

module.exports = {measure};
