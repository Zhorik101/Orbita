'use strict';
const assert=require('node:assert/strict');
const fs=require('node:fs');
const {JSDOM}=require('/workspace/orbita-qa/node_modules/jsdom');
const source=fs.readFileSync(new URL('../src/ru/mirea/orbita/SdoPortalActivity.java','file://'+__filename),'utf8');
const script=source.match(/String script = """([\s\S]*?)""";/)[1].replaceAll('\\\\','\\');
function scan(path,html){
 const dom=new JSDOM(html,{url:'https://online-edu.mirea.ru'+path,runScripts:'outside-only'});
 for(const a of dom.window.document.querySelectorAll('a')){
  a.getClientRects=()=>a.hidden?[]:[{}];
  Object.defineProperty(a,'innerText',{value:a.textContent});
 }
 for(const intro of dom.window.document.querySelectorAll('#intro'))
  Object.defineProperty(intro,'innerText',{value:intro.textContent});
 for(const heading of dom.window.document.querySelectorAll('h3'))
  Object.defineProperty(heading,'innerText',{value:heading.textContent});
 const raw=JSON.parse(JSON.stringify(dom.window.eval(script)));
 const links=Array.isArray(raw)?raw.filter(item=>!item.settling):raw;
 dom.window.close();
 return links;
}
const dashboard=scan('/my/courses.php',[
 '<a href="/course/view.php?id=4&sesskey=SECRET">Химия</a>',
 '<a href="/course/view.php?id=4">Дубликат</a>',
 '<a hidden href="/course/view.php?id=5">Скрытый</a>',
 '<a href="https://elsewhere.test/course/view.php?id=6">Сторонний</a>'
].join(''));
assert.deepEqual(dashboard,[{url:'https://online-edu.mirea.ru/course/view.php?id=4',title:'Химия',section:''}]);
const course=scan('/course/view.php?id=4','<li class="section"><h3>Тема 1</h3>'+
 '<a href="/mod/assign/view.php?id=8&token=SECRET">Задание</a>'+
 '<a href="/mod/forum/view.php?id=9">Форум</a></li>');
assert.equal(course.length,2);
assert(course.every(item=>item.section==='Тема 1'));
assert(!JSON.stringify(course).includes('SECRET'));
assert.equal(scan('/login/index.php','<a href="/course/view.php?id=4">Химия</a>'),'');
const homework=scan('/mod/assign/view.php?id=8','<main>'+
 '<a href="/pluginfile.php/13/mod_assign/introattachment/0/Practice.pdf?token=SECRET">Методичка</a>'+
 '<a href="/pluginfile.php/13/assignsubmission_file/submission_files/44/Private.pdf">Сданная работа</a></main>');
assert.deepEqual(homework,[{url:'https://online-edu.mirea.ru/pluginfile.php/13/mod_assign/introattachment/0/Practice.pdf',title:'Методичка',section:''}]);
const folder=scan('/mod/folder/view.php?id=12','<div role="main">Пустая область</div>'+
 '<div class="foldertree"><a hidden href="/pluginfile.php/32/mod_folder/content/0/L1.pdf?forcedownload=1">Л1.pdf</a></div>');
assert.deepEqual(folder,[{url:'https://online-edu.mirea.ru/pluginfile.php/32/mod_folder/content/0/L1.pdf',title:'Л1.pdf',section:''}]);
const assignment=scan('/mod/assign/view.php?id=8','<main><div id="intro">Изучи методичку</div></main>');
assert.deepEqual(assignment,[{description:'Изучи методичку'}]);
const pdfList=Array.from({length:16},(_,i)=>'<a href="/pluginfile.php/32/mod_folder/content/0/'+(i+1)+'.pdf">Лекция '+(i+1)+'</a>').join('');
assert.equal(scan('/mod/folder/view.php?id=12','<div class="foldertree">'+pdfList+'</div>').length,16);
console.log('PASS visible course links, section titles, duplicate and secret stripping in portal DOM fixture');

module.exports={scan};
const quizPath='/mod/quiz/view.php?id=204';
const quizCourse='/course/view.php?id=113';
const quizFixture=scan(quizPath,`<main><div id="intro">Подготовка по теме растворов
 <a href="/pluginfile.php/100/mod_quiz/intro/0/first.pdf">Первый.pdf</a>
 <a href="/pluginfile.php/100/mod_quiz/intro/0/second.pdf">Второй.pdf</a>
 <a href="/mod/folder/view.php?id=132">Разборы</a></div>
 <div data-region="activity-dates"><div>Закрывается: <time datetime="2026-12-10T00:30:00+03:00">10 декабря</time></div>
 <div>Открывается: <time datetime="2026-12-01T10:00">1 декабря</time></div></div></main>`);
assert.deepEqual(quizFixture.find(row=>row.dates).dates,{closesAt:'2026-12-09T21:30:00.000Z'});
assert.equal(quizFixture.filter(row=>row.url).length,3);
const base='https://online-edu.mirea.ru';
module.exports.mtkPages=[
 {links:scan('/my/courses.php',`<a href="${quizCourse}">Органическая химия</a>`)},
 {course:base+quizCourse,links:scan(quizCourse,`<li class="section"><h3>Текущий контроль</h3>
 <a href="${quizPath}">Контрольная работа №2</a><a href="/mod/quiz/view.php?id=205">Тест 3</a></li>`)},
 {course:base+quizCourse,parent:base+quizPath,links:quizFixture.filter(row=>row.url),
 description:quizFixture.find(row=>row.description).description,dates:quizFixture.find(row=>row.dates).dates}
];
const vm=require('node:vm');
const model=vm.createContext({URL});
vm.runInContext(fs.readFileSync(new URL('../assets/sdo-model.js','file://'+__filename),'utf8'),model);
for(const [title,expected] of [
 ['Лекция №7',''],['Практические работы №7 и №8',''],['Домашнее задание №2',''],
 ['Контрольная работа №2','confirmed'],['Контрольная по органической химии','confirmed'],
 ['Рубежный контроль','confirmed'],['Мероприятие текущего контроля','confirmed'],
 ['МТК-1','confirmed'],['Тест для самопроверки',''],['Тест 3',''],['Методичка для контрольной','']
])assert.equal(model.moodleControl({title,url:base+quizPath}),expected,title);
assert.equal(model.moodleControl({title:'Контрольная работа №2',url:base+'/mod/resource/view.php?id=204'}),'');
assert.equal(model.moodleControl({title:'Тест 3',section:'Текущий контроль',url:base+quizPath}),'suggested');
