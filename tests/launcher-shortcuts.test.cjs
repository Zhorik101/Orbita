const assert=require('node:assert/strict');
const fs=require('node:fs');
const source=fs.readFileSync('src/ru/mirea/orbita/MainActivity.java','utf8');
assert.match(source,/setDynamicShortcuts\(java\.util\.List\.of\(scannerShortcut, scheduleShortcut\)\)/);
assert.match(source,/"attendance_scanner"/);
assert.match(source,/setShortLabel\("Сканер"\)/);
assert.match(source,/setShortLabel\("Расписание"\)/);
assert.match(source,/new Intent\(this, AttendanceScannerActivity\.class\)/);
assert.match(source,/ACTION_SHORTCUT_SCANNER\.equals\(intent\.getAction\(\)\)/);
assert.match(source,/AttendanceScannerActivity\.class/);
assert.match(source,/putExtra\("page", "pairs"\)/);
for(const icon of ['shortcut_scanner.xml','shortcut_schedule.xml'])
 assert.ok(fs.existsSync('res/drawable/'+icon),icon+' missing');
console.log('PASS launcher shortcuts open scanner and schedule');
