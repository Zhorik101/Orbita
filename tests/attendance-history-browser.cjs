'use strict';
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const {chromium}=require('playwright');

(async()=>{
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox']});
 try{
  const page=await browser.newPage({viewport:{width:320,height:740}});
  const errors=[];
  page.on('pageerror',error=>errors.push(error.message));
  await page.route('**/*',route=>{
   const url=new URL(route.request().url());
   const file=path.join(__dirname,'../assets',url.pathname);
   return url.hostname==='orbita.local'&&fs.existsSync(file)?route.fulfill({path:file}):route.abort();
  });
  await page.goto('https://orbita.local/index.html');
  await page.evaluate(()=>{
   document.querySelectorAll('dialog[open]').forEach(dialog=>dialog.close());
   const group={target:1,id:999,title:'Тестовая группа'};
   state.officialGroup=group;
   state.subgroups={[calendarKey(group)]:'1'};
   const today=new Date(moscowParts(new Date()).date+'T12:00:00');
   window.fixtureDays=Array.from({length:10},(_,index)=>{
    const date=new Date(today);
    date.setDate(today.getDate()-index-1);
    return dateKey(date);
   });
   officialLessons=(_group,date)=>window.fixtureDays.includes(dateKey(date))?[{title:'Философия',start:'10:00'}]:[];
   window.dayQueries=[];
   window.OrbitaAndroid={
    loadMireaAttendance:request=>{window.courseRequest=request},
    loadMireaDailyMarks:(id,day)=>window.dayQueries.push({id,day})
   };
   showCourseAttendance('philosophy','Философия');
  });
  assert.equal(await page.evaluate(()=>window.dayQueries.length),0);
  await page.evaluate(()=>window.orbitaMireaAttendance(window.courseRequest,{error:'format'}));
  const history=page.locator('#course-attendance-content');
  assert.match(await history.innerText(),/Не удалось разобрать/);
  assert.match(await history.innerText(),/Проверено 0 из 6 дат/);
  await page.evaluate(()=>{
   const {id,day}=window.dayQueries.at(-1);
   const start=Date.parse(day+'T09:00:00+03:00')/1000;
   const present={subject:'Философия',disciplineId:'philosophy',lessonId:'a',start,type:3,subgroup:'1',teacher:'Иванова Анна'};
   window.orbitaMireaDailyMarks(id,{entries:[
    present,present,{...present,lessonId:'b',start:start+3600,type:1},
    {...present,lessonId:'c',start:start+7200,type:99,subgroup:'',teacher:''},
    {...present,lessonId:'e',start:start+10800,type:1,subgroup:'2'},{...present,disciplineId:'other',lessonId:'d',type:1}
   ]});
   window.orbitaMireaDailyMarks(window.dayQueries.at(-1).id,{error:'network'});
  });
  assert.match(await history.innerText(),/Проверено 1 из 6 дат · получено записей: 3 · ошибок: 1/);
  assert.match(await history.innerText(),/Статус не подтверждён Пульсом: 1/);
  assert.match(await history.innerText(),/Подгруппа не указана/);
  assert.match(await history.innerText(),/Иванова Анна/);
  assert.match(await history.innerText(),/Моя подгруппа 1/);
  for(const mode of ['off','low','normal','strong']){
   const colors=await history.evaluate((root,mode)=>{
    const original=document.body.dataset.glass;
    document.body.dataset.glass=mode;
    const colors=['present','absent','unknown'].map(status=>getComputedStyle(root.querySelector('.attendance-row.'+status)).backgroundColor);
    if(original===undefined)delete document.body.dataset.glass;else document.body.dataset.glass=original;
    return colors;
   },mode);
   assert.equal(new Set(colors).size,3,mode+' keeps attendance statuses distinct');
  }
  const results=await page.evaluate(()=>{
   const original=officialUnfilteredLessons;
   const start=Date.parse('2026-11-10T09:00:00+03:00')/1000;
   const row={start,type:3};
   const lesson={title:'Философия',start:'09:00',teacher:'Миронов Иван',subgroup:'2'};
   officialUnfilteredLessons=()=>[lesson];
   const unique=attendanceLessonDetails([row],'Философия')[0];
   const paired=attendanceLessonDetails([row,{...row,type:1}],'Философия')[0];
   officialUnfilteredLessons=()=>[lesson,{...lesson,subgroup:'1'}];
   const ambiguous=attendanceLessonDetails([row],'Философия')[0];
   officialUnfilteredLessons=original;
   return [unique.teacher,unique.subgroup,paired.teacher,ambiguous.teacher];
  });
  assert.deepEqual(results,['Миронов Иван','2',undefined,undefined]);
  const selectedVariant=await page.evaluate(()=>{
   const original=officialUnfilteredLessons;
   const date='2026-11-10',start=Date.parse(date+'T09:00:00+03:00')/1000;
   const first={date,start:'09:00',title:'Философия',type:'Практическое занятие',teacher:'Иванова Анна'};
   const second={...first,teacher:'Миронов Иван'};
   state.lessonVariants={[calendarKey(state.officialGroup)]:{[lessonVariantKey(first)]:lessonVariantId(first)}};
   officialUnfilteredLessons=()=>[first,second];
   const matched=attendanceLessonDetails([
    {start,type:3,teacher:first.teacher},{start,type:1,teacher:second.teacher},{start,type:0,teacher:''}
   ],'Философия');
   const filtered=attendanceForSubgroup(matched,'');
   officialUnfilteredLessons=original;
   return [filtered.map(row=>row.type),filtered[0].variantVisible,filtered[1].variantVisible];
  });
  assert.deepEqual(selectedVariant,[[3,0],true,undefined]);
  assert.doesNotMatch(await history.innerText(),/Подгруппа 2/);
  assert.equal(await page.evaluate(()=>window.dayQueries.length),2);
  await page.locator('#attendance-refresh-days').click();
  assert.equal(await page.evaluate(()=>window.dayQueries.length),3);
  await page.evaluate(()=>{
   for(let index=0;index<5;index++){
    window.orbitaMireaDailyMarks(window.dayQueries.at(-1).id,{entries:[]});
   }
  });
  assert.match(await history.innerText(),/Проверено 6 из 6 дат · получено записей: 3/);
  await page.locator('#attendance-mark-filter').selectOption('1');
  assert.equal(await history.locator('.attendance-row').count(),1);
  await page.locator('#attendance-period-options summary').click();
  await page.locator('#attendance-period').selectOption('semester');
  assert.match(await page.locator('#attendance-range-hint').innerText(),/не передаёт границы/);
  const days=await page.evaluate(()=>window.fixtureDays);
  await page.locator('#attendance-from').fill(days.at(-1));
  await page.locator('#attendance-to').fill(days[0]);
  await page.locator('#attendance-period-form button').click();
  assert.match(await history.innerText(),/Проверено 6 из 10 дат/);
  const alreadyRequested=await page.evaluate(()=>window.dayQueries.length);
  await page.evaluate(()=>document.querySelector('#modal').close());
  await page.evaluate(()=>window.orbitaMireaDailyMarks(window.dayQueries.at(-1).id,{entries:[]}));
  assert.equal(await page.evaluate(()=>window.dayQueries.length),alreadyRequested);
  await page.evaluate(()=>{
   showCourseAttendance('other','Другой предмет');
   const entries=Array.from({length:36},(_,i)=>({start:1764057600+i*3600,type:i%3+1}));
   window.orbitaMireaAttendance(window.courseRequest,{entries,total:entries.length,present:12,absent:12,excused:12});
  });
  assert.equal(await history.locator('.attendance-row').count(),36);
  await page.locator('#attendance-mark-filter').selectOption('3');
  assert.equal(await history.locator('.attendance-row').count(),12);
  for(const width of [320,360,393,412]){
   await page.setViewportSize({width,height:550});
   const fit=await page.evaluate(()=>{
    window.orbitaSetInsets({top:24,bottom:25,keyboard:260});
    const body=document.querySelector('.unified-dialog-body');
    body.scrollTop=body.scrollHeight;
    const close=document.querySelector('#modal > form .close').getBoundingClientRect();
    return body.scrollHeight>body.clientHeight&&close.top>=0&&close.bottom<innerHeight&&document.documentElement.scrollWidth<=innerWidth;
   });
   assert(fit,'dialog scroll and close at '+width);
  }
  assert.deepEqual(errors,[]);
  console.log('PASS full journal, dated history, bounded load, retry, cache, deduplication, filters and dialog');
 }finally{await browser.close()}
})().catch(error=>{console.error(error);process.exitCode=1});
