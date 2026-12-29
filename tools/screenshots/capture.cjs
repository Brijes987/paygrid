// Takes the README screenshots: dashboard, payment detail, payouts, disputes, Grafana, Jaeger. Each one is tried on its own, so a failure
// in one does not lose the others.
//   node capture.cjs --email you@example.com --password ... --out ../../docs/images [--ui http://localhost:5173] [--grafana http://localhost:3000] [--jaeger http://localhost:16686]
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');

const opt = {};
for (let i = 2; i + 1 < process.argv.length; i += 2) opt[process.argv[i].replace(/^--/, '')] = process.argv[i + 1];
const ui = opt.ui || 'http://localhost:5173', grafana = opt.grafana || 'http://localhost:3000', jaeger = opt.jaeger || 'http://localhost:16686';
const out = path.resolve(opt.out || 'images');
fs.mkdirSync(out, { recursive: true });

async function attempt(name, fn) {
  try { fs.unlinkSync(path.join(out, name)); } catch (e) { /* none yet */ }
  try { await fn(); console.log('OK     ' + name); return true; }
  catch (e) { console.log('FAILED ' + name + ': ' + String(e.message).split('\n')[0]); return false; }
}

(async () => {
  const browser = await chromium.launch();
  // an explicit locale matters: on CI the default is invalid and Grafana's frontend crashes with "Incorrect locale information"
  const ctx = await browser.newContext({ viewport: { width: 1280, height: 800 }, deviceScaleFactor: 2, locale: 'en-US', timezoneId: 'UTC' });
  const page = await ctx.newPage();

  await attempt('dashboard.png', async () => {
    await page.goto(ui);
    await page.fill('#email', opt.email);
    await page.fill('#password', opt.password);
    await page.click('button.primary');
    await page.waitForSelector('.row.item', { timeout: 30000 });
    await page.waitForTimeout(500);
    await page.screenshot({ path: path.join(out, 'dashboard.png') });
  });

  await attempt('payment-detail.png', async () => {
    // The ledger books payments a moment after capture, so keep reopening a captured payment until it says "Booked".
    let booked = false;
    for (let i = 0; i < 12 && !booked; i++) {
      await page.reload();
      await page.waitForSelector('.row.item', { timeout: 30000 });
      await page.locator('.row.item', { hasText: 'Captured' }).first().click();
      await page.waitForSelector('.track', { timeout: 15000 });
      booked = await page.waitForFunction(() => document.body.textContent.includes('Booked in the ledger'), null, { timeout: 8000 }).then(() => true).catch(() => false);
      console.log(`       payment-detail try ${i + 1}: booked=${booked}`);
      if (!booked) await page.waitForTimeout(7000);
    }
    if (!booked) throw new Error('the ledger never showed the payment as booked');
    await page.screenshot({ path: path.join(out, 'payment-detail.png') });
  });

  await attempt('payouts.png', async () => {
    await page.goto(ui);
    await page.waitForSelector('.row.item', { timeout: 30000 });
    await page.click('button.nav:has-text("Payouts")');
    await page.waitForSelector('.row.payout', { timeout: 20000 });
    await page.waitForTimeout(500);
    await page.screenshot({ path: path.join(out, 'payouts.png') });
  });

  await attempt('disputes.png', async () => {
    await page.goto(ui);
    await page.waitForSelector('.row.item', { timeout: 30000 });
    await page.click('button.nav:has-text("Disputes")');
    await page.waitForSelector('.row.dispute', { timeout: 20000 });
    await page.waitForTimeout(500);
    await page.screenshot({ path: path.join(out, 'disputes.png') });
  });

  await attempt('grafana.png', async () => {
    const gctx = await browser.newContext({ viewport: { width: 1600, height: 1100 }, deviceScaleFactor: 1.5, locale: 'en-US', timezoneId: 'UTC' });
    const g = await gctx.newPage();
    // say what the browser itself complains about, so a failure can be diagnosed from the log
    g.on('requestfailed', (r) => console.log(`       grafana request failed: ${r.url().slice(0, 110)} ${r.failure() && r.failure().errorText}`));
    g.on('response', (r) => { if (r.status() >= 400) console.log(`       grafana HTTP ${r.status()}: ${r.url().slice(0, 110)}`); });
    g.on('pageerror', (e) => console.log(`       grafana page error: ${String(e.message).slice(0, 160)}`));
    g.on('console', (m) => { if (m.type() === 'error') console.log(`       grafana console: ${m.text().slice(0, 160)}`); });
    const health = await fetch(`${grafana}/api/health`).then((r) => r.text()).catch((e) => 'unreachable: ' + e.message);
    console.log('       grafana health: ' + health.replace(/\s+/g, ' ').slice(0, 120));
    // Grafana can still be starting when the containers count as "up" and then shows "failed to load its application
    // files". So: try a few times, kiosk view first, then the normal view, and only keep a page that really has panels.
    const base = `${grafana}/d/paygrid-overview/paygrid-overview?orgId=1&from=now-15m&to=now`;
    const urls = [base + '&kiosk', base, base + '&kiosk', base];
    let good = false;
    for (const url of urls) {
      await g.goto(url, { waitUntil: 'load' }).catch(() => {});
      await g.waitForTimeout(8000);
      const broken = await g.evaluate(() => document.body.innerText.includes('failed to load its application files'));
      const panels = await g.locator('.react-grid-item').count().catch(() => 0);
      console.log(`       grafana try: broken=${broken}, panels=${panels}`);
      if (!broken && panels > 0) { good = true; break; }
      await g.waitForTimeout(10000);
    }
    if (!good) throw new Error('Grafana never showed the dashboard');
    await g.waitForTimeout(12000);   // let the graphs draw
    await g.screenshot({ path: path.join(out, 'grafana.png') });
    await g.close();
  });

  await attempt('jaeger.png', async () => {
    // wait for a trace that reaches ledger-service too (needs Kafka to have delivered the events), up to ~2 minutes
    let best = null;
    for (let i = 0; i < 12 && !best; i++) {
      const res = await fetch(`${jaeger}/api/traces?service=gateway-service&limit=100&lookback=1h`);
      const traces = (await res.json()).data || [];
      const ranked = traces.map((t) => ({ id: t.traceID, names: new Set(Object.values(t.processes).map((p) => p.serviceName)), spans: t.spans.length }))
        .filter((t) => t.names.has('ledger-service') && t.names.has('payment-service'))
        .sort((a, b) => b.names.size - a.names.size || b.spans - a.spans);
      console.log(`       jaeger try ${i + 1}: ${traces.length} traces, ${ranked.length} reach the ledger`);
      if (ranked.length) best = { id: ranked[0].id, services: ranked[0].names.size, spans: ranked[0].spans };
      else await new Promise((r) => setTimeout(r, 10000));
    }
    if (!best) throw new Error('no trace reached ledger-service (is the ledger consuming Kafka?)');
    console.log(`       using trace ${best.id}: ${best.services} services, ${best.spans} spans`);
    const jctx = await browser.newContext({ viewport: { width: 1500, height: 440 }, deviceScaleFactor: 1.5, locale: 'en-US', timezoneId: 'UTC' });
    const j = await jctx.newPage();
    await j.goto(`${jaeger}/trace/${best.id}`, { waitUntil: 'networkidle' });
    await j.waitForTimeout(4000);
    await j.screenshot({ path: path.join(out, 'jaeger.png') });
    await j.close();
  });

  await browser.close();
  const made = fs.readdirSync(out).filter((f) => f.endsWith('.png'));
  console.log('\nCreated: ' + (made.join(', ') || 'nothing'));
  process.exit(made.length ? 0 : 1);
})();
