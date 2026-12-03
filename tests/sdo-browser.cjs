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
  await page.addInitScript(()=>{
   window.deviceFiles=[];
   window.nativeCalls=[];
   window.OrbitaAndroid={
    read:()=>localStorage.getItem('fixture-profile')||'',
    write:json=>{localStorage.setItem('fixture-profile',json);return true},
    sdoFiles:()=>JSON.stringify(window.deviceFiles),
    workAttachments:()=>JSON.stringify(window.googleAttachmentFixture||{}),
    shareStudyFile:(text,id)=>{window.sharedStudyFile={text,id}},
    studySyncNotice:(success,message)=>{window.syncNotice={success,message}},
    attachSdoWorkFile:(workId,fileId)=>{window.calendarFile={workId,fileId}},
    saveSdoToDownloads:id=>{window.savedDownloadId=id},
    downloadSdoMaterial:(url,id)=>{window.downloadCall={url,id}},
    syncSdoPortal:url=>{window.sdoSyncUrl=url},
    importSdoFiles:()=>window.nativeCalls.push('pick'),
    cancelSdoImport:()=>window.nativeCalls.push('cancel'),
    openSdoFile:id=>window.nativeCalls.push('open:'+id),
    exportSdoFile:id=>window.nativeCalls.push('export:'+id),
    deleteSdoFiles:json=>{
     const ids=JSON.parse(json);
     window.deviceFiles=window.deviceFiles.filter(item=>!ids.includes(item.id));
     window.orbitaSdoFilesChanged('Удалено',[]);
    }
   };
  });
  await page.route('**/*',route=>{
   const url=new URL(route.request().url()),file=path.join(__dirname,'../assets',url.pathname);
   return url.hostname==='orbita.local'&&fs.existsSync(file)?route.fulfill({path:file}):route.abort();
  });
  await page.goto('https://orbita.local/index.html');
  await page.evaluate(()=>{
   document.querySelectorAll('dialog[open]').forEach(dialog=>dialog.close());
   courseGradeResult={courses:[{id:'chem',term:3,name:'Химия',total:18,maximum:100}]};
   showPage('miniapps');
  });
  await page.locator('[data-tool="sdo"]').click();
  assert.match(await page.locator('#sdo-content').innerText(),/Обновить из СДО/);
  assert.equal(await page.getByRole('link',{name:'Мои курсы в СДО ↗'}).getAttribute('href'),'https://online-edu.mirea.ru/my/courses.php');
  await page.locator('#sdo-sync-portal').click();
  assert.equal(await page.evaluate(()=>window.sdoSyncUrl),'https://online-edu.mirea.ru/my/courses.php');
  await page.getByRole('button',{name:'+ Курс',exact:true}).click();
  await page.locator('#sdo-edit-title').fill('Лабораторный практикум по химии');
  await page.locator('#sdo-edit-url').fill('https://online-edu.mirea.ru/course/view.php?id=81&sesskey=secret');
  await page.locator('#sdo-edit-discipline').selectOption('0');
  await page.locator('#sdo-edit-favorite').check();
  await page.getByRole('button',{name:'Сохранить запись'}).click();
  await page.locator('#sdo-mode').selectOption('favorites');
  await page.getByRole('button',{name:/Лабораторный практикум по химии/}).click();
  await page.getByRole('button',{name:'+ Задание',exact:true}).click();
  await page.locator('#sdo-edit-title').fill('Подготовить практику 1');
  await page.locator('#sdo-edit-url').fill('https://online-edu.mirea.ru/mod/assign/view.php?id=14');
  await page.locator('#sdo-edit-section').fill('Тема 1');
  await page.getByRole('button',{name:'Сохранить запись'}).click();
  assert.match(await page.locator('#sdo-content').innerText(),/Тема 1/);
  await page.getByRole('button',{name:/Подготовить практику 1/}).click();
  await page.getByRole('button',{name:'Создать задачу с материалами'}).click();
  assert.equal(await page.locator('#work-custom-title').inputValue(),'Подготовить практику 1');
  await page.locator('#save-work-template').click();
  assert.equal(await page.evaluate(()=>state.tasks.filter(row=>row.text==='Подготовить практику 1').length),1);
  await page.evaluate(()=>document.querySelector('#modal').close());
  await page.getByRole('button',{name:/Подготовить практику 1/}).click();
  await page.getByRole('button',{name:'Открыть связанную задачу'}).click();
  assert.equal(await page.evaluate(()=>state.tasks.filter(row=>row.text==='Подготовить практику 1').length),1);
  await page.evaluate(()=>document.querySelector('#modal').close());
  await page.getByRole('button',{name:/Подготовить практику 1/}).click();
  await page.getByRole('button',{name:'Импортировать вложения задания'}).click();
  await page.evaluate(()=>window.orbitaSdoProgress(1,2));
  await page.locator('#sdo-cancel-import').click();
  await page.evaluate(()=>{
   const file={id:'a'.repeat(64),name:'Методичка.pdf',extension:'pdf',size:4096,updated:Date.now()};
   window.deviceFiles=[file];
   window.orbitaSdoFilesChanged('Импорт отменён. Доступно: 1.',[file.id]);
  });
  assert.deepEqual(await page.evaluate(()=>window.nativeCalls.slice(0,2)),['pick','cancel']);
  assert.match(await page.locator('#sdo-content').innerText(),/PDF.*офлайн/);
  await page.getByRole('button',{name:/Подготовить практику 1/}).click();
  assert.match(await page.locator('#modal').innerText(),/Материалы задания/);
  await page.evaluate(()=>document.querySelector('#modal').close());
  await page.getByRole('button',{name:/Методичка.pdf/}).click();
  await page.getByRole('button',{name:'Открыть офлайн'}).click();
  await page.getByRole('button',{name:'Экспорт файла'}).click();
  const taskSelector=page.locator('#sdo-pick-task select');
  if(!await taskSelector.count())await page.getByRole('button',{name:'Показать все задачи'}).click();
  await taskSelector.selectOption({index:1});
  await page.getByRole('button',{name:'Прикрепить к задаче'}).click();
  assert.equal(await page.evaluate(()=>window.nativeCalls.at(-1)),'export:'+'a'.repeat(64));
  await page.evaluate(()=>document.querySelector('#modal').close());
  await page.evaluate(()=>{
   window.openDiscipline('Химия',{id:'chem',term:3});
   selectDisciplineTab('materials');
  });
  assert.match(await page.locator('#discipline-pane-materials').innerText(),/Методичка.pdf/);
  const backup=await page.evaluate(async()=>parseProfileBackup(await createProfileBackup(state)));
  assert.equal(backup.sdo.items.length,3);
  assert(!JSON.stringify(backup).includes('secret'));
  assert.equal(Object.values(backup.sdo.attachments)[0].length,2);
  for(const width of [320,360,393,412]){
   await page.setViewportSize({width,height:740});
   await page.evaluate(()=>window.openSdo());
   assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true);
  }
  await page.evaluate(()=>handleAppBack());
  assert(await page.locator('#miniapps-page').isVisible());
  await page.reload();
  await page.evaluate(()=>{
   document.querySelectorAll('dialog[open]').forEach(dialog=>dialog.close());
   window.openSdo();
  });
  assert.match(await page.locator('#sdo-content').innerText(),/Лабораторный практикум/);
  await page.locator('#sdo-mode').selectOption('materials');
  assert.match(await page.locator('#sdo-content').innerText(),/Копия отсутствует/);
  await page.evaluate(()=>{
   sdoReturnDiscipline={id:'chem',term:3,name:'Химия'};
   const course='https://online-edu.mirea.ru/course/view.php?id=99';
   window.orbitaSdoPortalImport(JSON.stringify({links:[
    {url:course+'&sesskey=secret',title:'Курс со страницы'},
    {url:course,title:'Дубликат'},
    {url:'https://example.org/course/view.php?id=12',title:'Сторонний курс'}
   ]}));
   window.orbitaSdoPortalImport(JSON.stringify({course,title:'Курс со страницы',links:[
    {url:'https://online-edu.mirea.ru/mod/assign/view.php?id=17&token=secret',title:'Условие лабораторной',section:'Тема 2'}
   ]}));
  });
  assert.match(await page.locator('#sdo-content').innerText(),/Тема 2/);
  assert.match(await page.locator('#sdo-content').innerText(),/Со страницы СДО/);
  const imported=await page.evaluate(()=>state.sdo.items.filter(item=>item.source==='portal'));
  assert.equal(imported.length,2);
  assert.equal(imported.find(item=>item.kind==='course').discipline,null);
  assert(!JSON.stringify(imported).includes('secret'));
  await page.evaluate(()=>{
   const course='https://online-edu.mirea.ru/course/view.php?id=99';
   const parent='https://online-edu.mirea.ru/mod/assign/view.php?id=17';
   const url='https://online-edu.mirea.ru/pluginfile.php/13/mod_assign/introattachment/0/Practice.pdf';
   courseGradeResult={courses:[{id:'chem',term:3,name:'Химия'}]};
   const folder='https://online-edu.mirea.ru/mod/folder/view.php?id=21';
   const other='https://online-edu.mirea.ru/course/view.php?id=100';
   const reply=JSON.stringify({pages:[
    {links:[{url:other,title:'Химия (часть 1/2)'}]},
    {course,parent,links:[{url:url+'?token=secret',title:'Методичка СДО'}]},
    {course:other,links:[{url:'https://online-edu.mirea.ru/mod/resource/view.php?id=22',title:'Файл второго курса'},{url:folder,title:'Папка работ'}]},
    {course:other,parent:folder,links:[{url:'https://online-edu.mirea.ru/pluginfile.php/32/mod_folder/content/0/Lab.pdf',title:'Работа из папки'}]}
   ]});
   window.orbitaSdoPortalImport(reply);
   window.orbitaSdoPortalImport(reply);
  });
  const files=await page.evaluate(()=>state.sdo.items.filter(item=>item.title==='Методичка СДО'));
  assert.equal(files.length,1);
  assert.equal(files[0].assignmentId,imported.find(item=>item.kind==='assignment').id);
  assert(!files[0].url.includes('secret'));
  await page.evaluate(()=>window.openSdo());
  await page.getByRole('button',{name:/Химия \(часть/}).click();
  assert.match(await page.locator('#sdo-content').innerText(),/Файл второго курса/);
  assert.equal(await page.locator('a[href$="id=22"]').getAttribute('href'),
   'https://online-edu.mirea.ru/mod/resource/view.php?id=22');
  assert.equal(await page.locator('#sdo-content').getByText('Работа из папки',{exact:true}).count(),0);
  await page.getByRole('button',{name:/Папка работ/}).click();
  await page.getByRole('link',{name:/Скачать «Работа из папки»/}).click();
  const download=await page.evaluate(()=>window.downloadCall);
  assert.match(download.url,/Lab.pdf$/);
  const downloaded='b'.repeat(64);
  await page.evaluate(({source,id})=>{
   window.deviceFiles=[{id,name:'Lab.pdf',extension:'pdf',size:123,updated:Date.now()}];
   window.orbitaSdoDownloaded(source,id);
  },{source:download.id,id:downloaded});
  assert.match(await page.locator('#modal').innerText(),/Файл скачан[\s\S]*Химия/);
  await page.locator('#sdo-save-downloads').click();
  assert.equal(await page.evaluate(()=>window.savedDownloadId),downloaded);
  await page.locator('#sdo-create-file-task').click();
  assert.equal(await page.locator('#work-custom-title').inputValue(),'Lab');
  await page.locator('#save-work-template').click();
  assert(await page.evaluate(id=>state.tasks.some(task=>task.subject==='Химия'&&state.sdo.attachments[task.workId]?.includes(id)),downloaded));
  await page.evaluate(()=>{
   document.querySelector('#modal').close();
   const folder='https://online-edu.mirea.ru/mod/folder/view.php?id=33';
   state.sdo.items.push({id:'sdo_'+'e'.repeat(32),url:folder,title:'Папка без курса',kind:'folder',courseId:''});
   window.orbitaSdoPortalImport(JSON.stringify({parent:folder,links:[
    {url:'https://online-edu.mirea.ru/pluginfile.php/33/mod_folder/content/0/Lecture.pdf',title:'Лекция без курса'}
   ]}));
  });
  assert.match(await page.locator('#modal').innerText(),/Лекция без курса/);
  await page.evaluate(id=>{
   const task=state.tasks.find(row=>state.sdo.attachments[row.workId]?.includes(id));
   const anchor=document.createElement('div');
   anchor.id='attachment-fixture';
   document.body.append(anchor);
   window.addSdoTaskLinks(task,anchor);
  },downloaded);
  const attachments=page.locator('body > .sdo-task-attachments');
  assert.match(await attachments.innerText(),/Lab.pdf/);
  assert.equal(await attachments.locator('select').count(),0);
  await attachments.getByRole('button',{name:'Убрать связь'}).evaluate(button=>button.click());
  assert.equal(await attachments.count(),0);
  assert(await page.evaluate(id=>state.sdo.items.some(row=>row.id===id),downloaded));
  await page.evaluate(id=>{
   const task=state.tasks.find(row=>row.text==='Lab');
   task.dueISO='2026-12-01';
   state.calendarAutoSync={tasks:true,files:true};
   const picker=document.createElement('div');
   picker.id='sdo-calendar-test';
   document.body.append(picker);
   window.addSdoCalendarPicker(picker,task.workId);
   picker.querySelector('button').click();
  },downloaded);
  await page.waitForFunction(id=>window.calendarFile?.fileId===id,downloaded);
  await page.evaluate(()=>window.orbitaAttachmentResult(window.calendarFile.workId,'Нет связи с Google.'));
  assert.equal(await page.evaluate(()=>window.syncNotice.success),false);
  await page.evaluate(()=>{
   document.querySelector('#modal').close();
   courseGradeResult={courses:[{id:'chem',term:3,name:'Химия'}]};
   addTask('Химия');
  });
  await page.locator('#work-custom-title').fill('Модель');
  await page.locator('#work-find-sdo').click();
  await page.locator('#study-picker-search').fill('Lab.pdf');
  await page.locator('#study-picker-list').getByRole('button',{name:'Прикрепить',exact:true}).first().click();
  await page.locator('#study-picker-attach').click();
  assert.equal(await page.locator('#work-custom-title').inputValue(),'Модель');
  assert.match(await page.locator('[data-draft-files]').innerText(),/Lab.pdf/);
  await page.locator('#work-ai').click();
  assert.match(await page.locator('#study-ai-text').inputValue(),/Модель[\s\S]*Lab.pdf/);
  await page.getByRole('button',{name:'Текст и файл: Lab.pdf'}).click();
  assert.equal(await page.evaluate(()=>window.sharedStudyFile.id),downloaded);
  const drivePrompt=await page.evaluate(()=>{
   window.googleAttachmentFixture={files:[{name:'Методичка.pdf',url:'https://drive.google.com/file/d/test-id/view?auth=secret'}]};
   return studyPrompt({text:'Модель'},[],'full');
  });
  assert.match(drivePrompt,/https:\/\/drive.google.com\/file\/d\/test-id\/view/);
  assert(!drivePrompt.includes('secret'));
  const redacted=await page.evaluate(()=>studyPrompt({text:'Модель',comment:'password=secret',sdoUrl:'https://online-edu.mirea.ru/mod/assign/view.php?id=14&sesskey=secret'},[],'full'));
  assert(!redacted.includes('secret'));
  await page.getByRole('button',{name:'К задаче',exact:true}).click();
  await page.getByRole('button',{name:'Завтра',exact:true}).click();
  await page.locator('#work-save-sync').click();
  await page.waitForFunction(()=>window.calendarFile?.workId===state.tasks.find(task=>task.text==='Модель')?.workId);
  assert.equal(await page.evaluate(()=>window.calendarFile.fileId),downloaded);
  await page.evaluate(()=>{
   window.googleAttachmentFixture={drivePending:{name:'Lab.pdf',url:'https://drive.google.com/file/d/test-id/view'}};
   window.orbitaAttachmentResult(window.calendarFile.workId,'Файл на Диске. Ожидаем событие Google…');
  });
  assert.equal(await page.locator('#study-sync-files').innerText(),'1 из 1');
  assert.equal(await page.locator('#study-sync-event-files').innerText(),'0 из 1');
  await page.evaluate(()=>window.orbitaAttachmentResult(window.calendarFile.workId,'Файл прикреплён в Google Календаре.'));
  assert.equal(await page.locator('#study-sync-files').innerText(),'1 из 1');
  assert.equal(await page.locator('#study-sync-event-files').innerText(),'1 из 1');
  assert.equal(await page.evaluate(()=>window.syncNotice.success),true);
  assert(await page.locator('#study-sync-start').isHidden());
  await page.evaluate(()=>{
   state.tasks.push({workId:'work_other',subject:'Иностранный язык',text:'Пересказ',done:false});
   const root=document.createElement('div');
   root.id='task-choice-fixture';document.body.append(root);
   const file=state.sdo.items.find(item=>item.title==='Lab.pdf');
   paintSdoTaskChoice(root,file,false);
  });
  const choice=page.locator('#task-choice-fixture');
  assert(!((await choice.innerText()).includes('Пересказ')));
  await choice.getByRole('button',{name:'Показать все задачи'}).evaluate(button=>button.click());
  assert.match(await choice.innerText(),/Пересказ/);
  assert.equal(await choice.locator('select').inputValue(),'');
  assert.equal(await choice.getByRole('button',{name:'Прикрепить к задаче'}).isDisabled(),true);
  await page.evaluate(()=>{
   const course='https://online-edu.mirea.ru/course/view.php?id=900';
   const folder='https://online-edu.mirea.ru/mod/folder/view.php?id=90';
   const pdf=Array.from({length:16},(_,i)=>({title:'Практика '+(i+1),url:'https://online-edu.mirea.ru/pluginfile.php/90/mod_folder/content/0/'+(i+1)+'.pdf'}));
   const firstScan={pages:[{links:[{url:course,title:'Философия'}]},
    {course,links:[{url:folder,title:'Практические занятия Папка'}]},
    {course,parent:folder,links:pdf}],resume:[]};
   window.orbitaSdoPortalImport(JSON.stringify(firstScan));
   window.orbitaSdoPortalImport(JSON.stringify(firstScan));
  });
  assert.equal(await page.evaluate(()=>{
   const folder=state.sdo.items.find(item=>item.title==='Практические занятия');
   const course=state.sdo.items.find(item=>item.title==='Философия');
   return state.sdo.items.filter(item=>item.courseId===course.id&&item.assignmentId===folder.id).length;
  }),16);
  const {scan}=require('./sdo-portal-dom.test.cjs');
  const origin='https://online-edu.mirea.ru', course=origin+'/course/view.php?id=97',
   assignment=origin+'/mod/assign/view.php?id=78';
  const courseLinks=scan('/course/view.php?id=97','<main><a href="'+assignment+'">Практические работы № 7 и № 8</a></main>');
  const fileLinks=scan('/mod/assign/view.php?id=78','<main id="region-main">Загрузка задания</main><section id="intro">'+
   '<a href="/pluginfile.php/97/mod_assign/introattachment/0/IT7.pdf">IT7.pdf</a>'+
   '<a href="/pluginfile.php/97/mod_assign/intro/IT8.pdf?forcedownload=1"></a></section>');
  assert.deepEqual(fileLinks.filter(row=>row.url).map(row=>row.title),['IT7.pdf','IT8.pdf']);
  const importResult={files:2,skipped:0,resume:[],pages:[
   {links:[{url:course,title:'Информационные технологии в химии'}]},
   {course,links:courseLinks},{course,parent:assignment,links:fileLinks.filter(row=>row.url)}]};
  await page.evaluate(result=>{
   document.querySelector('#modal').close();
   window.openSdo();
   window.orbitaSdoPortalImport(JSON.stringify(result));
  },importResult);
  await page.getByRole('button',{name:/Информационные технологии в химии/}).click();
  await page.getByRole('button',{name:/Практические работы № 7 и № 8/}).click();
  assert.equal(await page.locator('#modal .sdo-file-list li').count(),2);
  assert.match(await page.locator('#modal .sdo-file-list').innerText(),/IT7.pdf[\s\S]*IT8.pdf/);
  await page.evaluate(result=>window.orbitaSdoPortalImport(JSON.stringify(result)),importResult);
  assert.equal(await page.evaluate(()=>state.sdo.items.filter(item=>/^IT[78]\.pdf$/.test(item.title)).length),2);
  const preserved=await page.evaluate(()=>{
   const assignment=state.sdo.items.find(row=>row.title==='Практические работы № 7 и № 8');
   const source=state.sdo.items.find(row=>row.title==='IT7.pdf');
   const editor={workId:'',title:'Мой черновик',comment:'Не потерять',fileIds:[]};
   writeStudyLocal(studyDraftKey,editor);
   window.startSdoAssignmentDownload(assignment,[source.id]);
   if(readStudyLocal(sdoAssignmentDownloadKey)?.active!==source.id)return false;
   window.cancelStudyDownload(source.id);
   return readStudyLocal(studyDraftKey)?.comment===editor.comment&&readStudyLocal(sdoAssignmentDownloadKey)===null;
  });
  assert(preserved,'Cancelling a standalone SDO download preserves the task draft');
  const {mtkPages}=require('./sdo-portal-dom.test.cjs');
  await page.evaluate(pages=>{
   window.mtkFixture=JSON.stringify({pages});
   orbitaSdoPortalImport(mtkFixture);
   showSdoItem(state.sdo.items.find(row=>row.url.endsWith('id=204')));
  },mtkPages);
  const dialog=page.locator('#modal');
  assert.match(await dialog.innerText(),/МТК · найдено в СДО/);
  await dialog.getByRole('button',{name:'Добавить в мои МТК'}).click();
  const importedMtk=await page.evaluate(()=>state.controlEvents.find(row=>row.moodleId==='204'));
  assert.equal(importedMtk.date,'2026-12-10');
  assert.equal(importedMtk.time,'00:30');
  assert.equal(importedMtk.maximum,null);
  assert.equal(importedMtk.materialIds.length,2);
  assert.equal(await dialog.locator('[data-smart-select]').count(),2);
  for(const id of importedMtk.materialIds)await dialog.locator('[data-smart-select="'+id+'"]').check();
  await dialog.locator('[data-smart-attach]').click();
  for(let n=0;n<2;n++){
   await page.waitForFunction(()=>window.downloadCall?.id===readStudyLocal(studyDraftKey)?.active);
   await page.evaluate(n=>{
    const id=(n?'a':'b').repeat(64),source=downloadCall.id;
    deviceFiles.push({id,name:'Файл '+n+'.pdf',extension:'pdf',size:10});
    window.orbitaSdoDownloaded(source,id);
   },n);
   await page.waitForFunction(n=>readStudyLocal(studyDraftKey)?.fileIds.length===n,n+1);
  }
  assert.equal(await dialog.locator('[data-draft-files] .sdo-task-item').count(),2);
  await dialog.locator('#save-work-template').click();
  const savedTask=await page.evaluate(()=>{
   const event=state.controlEvents.find(row=>row.moodleId==='204');
   return {id:event.taskId,attachments:state.sdo.attachments[event.taskId],task:state.tasks.find(row=>row.workId===event.taskId)};
  });
  assert.equal(savedTask.attachments.length,2);
  assert.equal(savedTask.task.sdoUrl,importedMtk.sourceUrl);
  const roundTrip=await page.evaluate(async()=>{
   const event=state.controlEvents.find(row=>row.moodleId==='204');
   event.notes='Моя заметка';event.status='review';
   const candidate=state.sdo.items.find(row=>row.url.endsWith('id=205'));
   const inferred=moodleControl(candidate);
   updateSdoItem({...candidate,controlDecision:'rejected'});
   orbitaSdoPortalImport(mtkFixture);orbitaSdoPortalImport(JSON.stringify({pages:[],skipped:1}));
   const backup=await parseProfileBackup(await createProfileBackup(state));
   const restored=mergeProfileBackup(state,backup,false);
   return {events:restored.controlEvents.filter(row=>row.moodleId==='204'),inferred,
    decision:restored.sdo.items.find(row=>row.id===candidate.id).controlDecision};
  });
  assert.equal(roundTrip.inferred,'suggested');
  assert.equal(roundTrip.decision,'rejected');
  assert.equal(roundTrip.events.length,1);
  assert.equal(roundTrip.events[0].notes,'Моя заметка');
  assert.equal(roundTrip.events[0].status,'review');
  assert.equal(roundTrip.events[0].taskId,savedTask.id);
  await page.reload();
  assert.equal(await page.evaluate(()=>state.controlEvents.filter(row=>row.moodleId==='204').length),1);
  assert.deepEqual(errors,[]);
  console.log('PASS saved SDO links, manual course structure, task linking, import cancellation, offline bridge, profile and mobile UI');
 }finally{await browser.close()}
})().catch(error=>{console.error(error);process.exitCode=1});
