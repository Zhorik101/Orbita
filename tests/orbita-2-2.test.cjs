'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const sdoModelSource = fs.readFileSync(new URL('../assets/sdo-model.js', 'file://' + __filename), 'utf8');
const appearanceSource = fs.readFileSync(new URL('../assets/appearance.js', 'file://' + __filename), 'utf8');
const integrationsSource = fs.readFileSync(new URL('../assets/study-integrations.js', 'file://' + __filename), 'utf8');
const workflowSource = fs.readFileSync(new URL('../assets/study-workflow.js', 'file://' + __filename), 'utf8');

// 1. Test sdo-model scannedEmpty persistence
{
 const ctx = vm.createContext({ URL, crypto: { randomUUID: () => '1234567890abcdef1234567890abcdef' } });
 vm.runInContext(sdoModelSource, ctx);
 const cleaned = ctx.cleanSdoProfile({
  items: [{
   id: 'sdo_11111111111111111111111111111111',
   title: 'Лекции',
   url: 'https://online-edu.mirea.ru/mod/folder/view.php?id=77',
   kind: 'folder',
   source: 'portal',
   scannedEmpty: true
  }],
  attachments: {}
 });
 assert.equal(cleaned.items.length, 1);
 assert.equal(cleaned.items[0].scannedEmpty, true);
}

// 2. Test appearancePalette & glassPalette contrast + saturation preservation
{
 const paletteCode = appearanceSource.slice(
  appearanceSource.indexOf('const validColor='),
  appearanceSource.indexOf('function applyGlass(')
 );
 const ctx = vm.createContext({
  state: { glassEffect: 'normal' }
 });
 vm.runInContext(paletteCode, ctx);

 const themes = {
  violet: ['#7060dc', '#f4f5f9'],
  green: ['#718967', '#f4f5f9'],
  pink: ['#bb7f9d', '#f4f5f9'],
  blue: ['#638cbd', '#f4f5f9'],
  dark: ['#a9c4ff', '#090b10']
 };
 for (const [name, [accent, bg]] of Object.entries(themes)) {
  for (const mode of ['off', 'low', 'normal', 'strong']) {
   const pal = ctx.appearancePalette(accent, bg, false);
   const vars = ctx.glassPalette(pal, mode);
   assert.equal(vars['--glass-blur'], mode === 'off' ? '0px' : mode === 'low' ? '5px' : mode === 'strong' ? '32px' : '24px');
   if (mode !== 'off') {
    const [, , , alpha] = vars['--glass-surface'].match(/[\d.]+/g).map(Number);
    assert(alpha < 0.85, `${name}/${mode} surface alpha should stay translucent, got ${alpha}`);
    const tint = '#' + vars['--glass-surface'].match(/\d+/g).slice(0, 3).map(n => Number(n).toString(16).padStart(2, '0')).join('');
    for (const underlay of ['#000000', '#ffffff']) {
     const bgSurface = ctx.mixColor(underlay, tint, alpha);
     for (const key of ['--glass-text', '--glass-muted', '--glass-accent-text']) {
      assert(ctx.colorContrast(vars[key], bgSurface) >= 4.5, `${name}/${mode}/${key} contrast < 4.5`);
     }
    }
   }
  }
 }

 // Rich dark emerald (#0a4f38) must preserve saturation
 const rich = ctx.appearancePalette('#42f59b', '#0a4f38', true);
 const [r, g, b] = ctx.rgb(rich.background);
 assert(g - r > 45 && rich.dark === true, 'custom saturated green background should stay vivid');
 const brightVars = ctx.glassPalette(ctx.appearancePalette('#00ff99', '#ff00ff', true), 'normal');
 assert(brightVars['--scanner-accent'].startsWith('#'));
}

// 3. Test AI prompt sanitization and goals
{
 const promptFn = integrationsSource.slice(
  integrationsSource.indexOf('function studyDriveFiles('),
  integrationsSource.indexOf('window.showStudyAi=')
 );
 const ctx = vm.createContext({
  URL,
  state: { sdo: { items: [], attachments: {} } },
  canonicalSdoLink: url => String(url || '').startsWith('https://online-edu.mirea.ru/') ? url.split('#')[0] : '',
  OrbitaAndroid: null
 });
 vm.runInContext(promptFn, ctx);
 const out = ctx.studyPrompt({
  workId: 'work_1',
  subject: 'Матанализ',
  text: 'Типовой расчёт 1',
  kind: 'Расчёт',
  comment: 'access_token=supersecret https://evil.example/steal https://online-edu.mirea.ru/mod/assign/view.php?id=9',
  dueISO: '2026-12-01',
  sdoUrl: 'https://online-edu.mirea.ru/mod/assign/view.php?id=9'
 }, [], 'full', 'defense');
 assert(!out.includes('supersecret'));
 assert(!out.includes('evil.example'));
 assert(out.includes('online-edu.mirea.ru/mod/assign/view.php?id=9'));
 assert(out.includes('защите'));
}

// 4. Test inferredAttendanceSubgroup deduplicates colliding opposing-subgroup entries
{
 const fnCode = workflowSource.slice(
  workflowSource.indexOf('function inferredAttendanceSubgroup('),
  workflowSource.indexOf('function attendanceSubgroupNotice(')
 );
 const ctx = vm.createContext({});
 vm.runInContext(fnCode, ctx);
 assert.equal(ctx.inferredAttendanceSubgroup([
  { start: 1700000000, type: 3, subgroup: '1' },
  { start: 1700000000, type: 1, subgroup: '2' },
  { start: 1700604800, type: 3, subgroup: '1' },
  { start: 1700604800, type: 1, subgroup: '2' }
 ]), '1');
 assert.equal(ctx.inferredAttendanceSubgroup([
  { start: 1700000000, type: 3, subgroup: '1' },
  { start: 1700000000, type: 3, subgroup: '2' }
 ]), '');
 assert.equal(ctx.inferredAttendanceSubgroup([
  { start: 1700000000, type: 3, subgroup: '1' },
  { start: 1700604800, type: 1, subgroup: '1' }
 ]), '');
}

console.log('PASS Orbita 2.2 glass contrast, saturation preservation, scannedEmpty and AI prompt sanitization');
