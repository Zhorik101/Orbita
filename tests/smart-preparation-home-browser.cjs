'use strict';

const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const {chromium}=require('playwright');

(async()=>{
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox']});
 try{
  const page=await browser.newPage({viewport:{width:360,height:740}});
  const errors=[];
  page.on('pageerror',error=>errors.push(error.message));
  await page.route('**/*',route=>{
   const url=new URL(route.request().url()),file=path.join(__dirname,'../assets',url.pathname);
   return url.hostname==='orbita.local'&&fs.existsSync(file)?route.fulfill({path:file}):route.abort();
  });
  await page.goto('https://orbita.local/index.html');
  await page.evaluate(()=>{
   const subject='ИТ в химии';
   const assignment=(id,title,extra={})=>({id,title,kind:'assignment',courseId:'chem',section:'Тема 6',
    discipline:{name:subject,term:3},url:'https://online-edu.mirea.ru/mod/assign/view.php?id='+id,...extra});
   const file=(id,title,assignmentId)=>({id,title,kind:'material',courseId:'chem',section:'Тема 6',
    assignmentId,url:'https://online-edu.mirea.ru/pluginfile.php/'+id+'/mod_resource/content/'+id+'.pdf'});
   state.sdo.items=[
    assignment('201','Комплексная работа'),
    assignment('202','Комплексная работа: тест',{dueAt:'2099-12-01T10:00:00Z'}),
    assignment('203','Контрольная без срока'),
    assignment('204','Контрольная работа №2',{dueAt:'2099-12-10T10:00:00Z'}),
    file('601','Прямое вложение.pdf','204'),
    file('602','Методичка из того же раздела.pdf','')
   ];
   state.tasks=[{workId:'same-name',text:'Контрольная без срока',subject,dueISO:'2099-12-02'}];
   state.controlEvents=[];
   state.smartPreparation={relations:[],review:{}};
   window.refreshSmartPreparationHome();
  });
  const card=page.locator('.home-preparation');
  const body=()=>card.textContent();
  assert.match(await body(),/Контрольная работа №2/);
  assert.match(await body(),/срок СДО/);
  assert.match(await body(),/Прямое вложение/);
  assert.doesNotMatch(await body(),/Методичка из того же раздела|Комплексная работа|Контрольная без срока/);
  assert.equal(await page.evaluate(()=>controlBadge(state.sdo.items[0])),'Возможно МТК');
  await page.evaluate(()=>{
   state.sdo.items=state.sdo.items.filter(item=>item.id!=='204');
   window.refreshSmartPreparationHome();
  });
  assert.match(await body(),/Нет ближайших запланированных МТК/);
  await page.evaluate(()=>{
   state.sdo.items[0].controlDecision='confirmed';
   window.refreshSmartPreparationHome();
  });
  assert.match(await body(),/Нет ближайших запланированных МТК/);
  await page.evaluate(()=>{
   state.tasks.push({workId:'exact',sdoUrl:state.sdo.items[0].url,dueISO:'2099-12-07'});
   window.refreshSmartPreparationHome();
  });
  assert.match(await body(),/Комплексная работа/);
  assert.match(await body(),/2099-12-07/);
  assert.match(await body(),/срок из задачи/);
  await page.evaluate(()=>{
   state.controlEvents=[{sourceUrl:state.sdo.items[0].url,userEdited:true,date:'2099-12-08',time:'14:30'}];
   window.refreshSmartPreparationHome();
  });
  assert.match(await body(),/дата МТК/);
  assert.match(await body(),/2099-12-08/);
  assert.deepEqual(errors,[]);
  console.log('PASS home preparation requires confirmed MTK with a real date and hides unverified files');
 }finally{await browser.close()}
})().catch(error=>{console.error(error);process.exitCode=1});
