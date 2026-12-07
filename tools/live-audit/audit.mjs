// Read-only audit of the live site: visits public pages, records errors, prints screenshots into the log.
import { chromium } from 'playwright';
import { readFileSync, mkdirSync } from 'node:fs';
const BASE = process.env.BASE ?? 'https://leenexlabs.duckdns.org';
mkdirSync('shots', { recursive: true });
const browser = await chromium.launch();
const problems = [];
async function api(path) {
  const r = await fetch(BASE + path);
  const body = await r.text();
  console.log(`API ${path} -> ${r.status} ${body.slice(0, 400).replace(/\s+/g, ' ')}`);
  try { return JSON.parse(body); } catch { return null; }
}
const cats = await api('/api/categories');
const exams = await api('/api/exams?size=50');
const lessonCats = await api('/api/lessons/categories');
await api('/api/plans');
await api('/api/lessons/categories');
await api('/actuator/health');
const examList = exams?.items ?? exams?.content ?? (Array.isArray(exams) ? exams : []);
const lcList = lessonCats?.items ?? lessonCats?.categories ?? (Array.isArray(lessonCats) ? lessonCats : []);
const paths = ['/', '/exams', '/plans', '/learn', '/signin', '/dashboard', '/no-such-page'];
if (examList[0]?.slug) paths.push(`/exams/${examList[0].slug}`);
const catList = cats?.items ?? (Array.isArray(cats) ? cats : []);
for (const lc of lcList.slice(0, 3)) {
  const id = lc.categoryId ?? lc.id;
  const slug = lc.slug ?? catList.find((c) => c.id === id)?.slug;
  if (!slug) continue;
  paths.push(`/learn/${slug}`);
  const tree = await api(`/api/lessons/categories/${id}`);
  const s = JSON.stringify(tree ?? {});
  const chap = (tree?.chapters ?? tree?.nodes ?? []).find?.((n) => n.chapter || n.isChapter) ?? null;
  console.log('TREE keys', Object.keys(tree ?? {}).join(','), s.slice(0, 300));
  const m = s.match(/"id":"([0-9a-f-]{36})"[^{}]*"isChapter":true/) ?? s.match(/"chapterId":"([0-9a-f-]{36})"/);
  if (m) paths.push(`/learn/${slug}/chapters/${m[1]}`);
}
for (const [label, viewport] of [['desktop', { width: 1440, height: 900 }], ['mobile', { width: 390, height: 844 }]]) {
  const ctx = await browser.newContext({ viewport });
  for (const p of paths) {
    const page = await ctx.newPage();
    const errs = [];
    page.on('console', (m) => { if (m.type() === 'error') errs.push('console: ' + m.text().slice(0, 300)); });
    page.on('pageerror', (e) => errs.push('pageerror: ' + String(e).slice(0, 300)));
    const reqs = {}; page.on('request', (r) => { const u = r.url().split('?')[0]; reqs[u] = (reqs[u] ?? 0) + 1; });
    page.on('response', (r) => { if (r.status() >= 400) errs.push(`HTTP ${r.status()} ${r.url()}`); });
    page.on('requestfailed', (r) => errs.push(`failed ${r.url()} ${r.failure()?.errorText}`));
    try {
      await page.goto(BASE + p, { waitUntil: 'load', timeout: 45000 });
      await page.waitForTimeout(6000);
      const h1 = await page.locator('h1').first().textContent({ timeout: 3000 }).catch(() => '(no h1)');
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth + 1);
      if (overflow) errs.push(`horizontal overflow: ${await page.evaluate(() => document.documentElement.scrollWidth)}px`);
      const name = `${label}${p.replace(/[^a-z0-9]+/gi, '_').slice(0, 60)}.png`;
      await page.screenshot({ path: `shots/${name}`, fullPage: true });
      for (const [u, n] of Object.entries(reqs)) if (n > 3) errs.push(`requested ${n} times in 6 s: ${u}`);
      console.log(`PAGE ${label} ${p} h1="${h1}" problems=${errs.length}`);
      for (const e of errs) { console.log(`  - ${e}`); problems.push(`${label} ${p}: ${e}`); }
    } catch (e) {
      console.log(`PAGE ${label} ${p} FAILED ${String(e).slice(0, 200)}`);
      problems.push(`${label} ${p}: load failed`);
    }
    await page.close();
  }
  await ctx.close();
}
await browser.close();
console.log(`TOTAL problems: ${problems.length}`);
for (const f of (await import('node:fs')).readdirSync('shots').sort()) {
  const b = readFileSync(`shots/${f}`).toString('base64');
  for (let i = 0; i < b.length; i += 3000) console.log(`SHOT ${f} ${i / 3000} ${b.slice(i, i + 3000)}`);
}
