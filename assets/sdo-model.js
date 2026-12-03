const sdoCatalogLimit=1500;
const sdoHost='online-edu.mirea.ru';
const sdoKinds={course:'Курс',assignment:'Задание',lecture:'Лекция',lab:'Лабораторная',
 practice:'Практическая',material:'Материал',lesson:'Урок',quiz:'Тест',forum:'Форум',page:'Страница',folder:'Папка',link:'Учебная ссылка',other:'Прочее'};
const sdoDocumentId=/^[a-f0-9]{64}$/;
const sdoRecordId=/^(?:[a-f0-9]{64}|sdo_[a-f0-9]{32})$/;
const sdoFilesTypes=new Set(['pdf','docx','pptx','xlsx','txt','zip','rar','7z','doc','ppt','stl']);

function canonicalSdoLink(value){
 if(typeof value!=='string'||value.length>2000)return '';
 try{
  const url=new URL(value.trim());
  if(url.origin!=='https://'+sdoHost||url.username||url.password)return '';
  const route=url.pathname;
  if(value.length<=1000&&/^[/]pluginfile[.]php[/][0-9]+[/][a-z][a-z0-9_]+[/][a-z][a-z0-9_]+[/].+/.test(route)&&
     route.split('/').every(part=>!/[/\\\x00-\x1f\x7f]/.test(decodeURIComponent(part))&&
      !['.','..'].includes(decodeURIComponent(part))))return url.origin+route;
  const id=url.searchParams.get('id');
  if((route==='/course/view.php'||/^\/mod\/[a-z][a-z0-9_]{0,38}\/view\.php$/.test(route))&&
     /^\d{1,15}$/.test(id||'')&&url.searchParams.getAll('id').length===1){
   return url.origin+route+'?id='+id;
  }
 }catch{}
 return '';
}

function sdoDiscipline(value){
 if(!value||typeof value.name!=='string'||!value.name.trim())return null;
 const name=value.name.trim().slice(0,240);
 const id=typeof value.id==='string'&&/^[a-zA-Z0-9_-]{1,120}$/.test(value.id)?value.id:'';
 return {id,name,term:Number.isInteger(value.term)&&value.term>0&&value.term<100?value.term:null};
}
function sameSdoDiscipline(a,b){
 return !!a&&!!b&&a.term===b.term&&(a.id&&b.id?a.id===b.id:
  a.name.toLocaleLowerCase('ru').replaceAll('ё','е')===b.name.toLocaleLowerCase('ru').replaceAll('ё','е'));
}
function moodleControl(item){
 const url=canonicalSdoLink(item?.url);
 if(!/\/mod\/(assign|quiz)\/view\.php\?id=/.test(url))return '';
 if(item.controlDecision==='rejected')return '';
 if(item.controlDecision==='confirmed')return 'confirmed';
 const title=normalizeSdoTitle(item.title), section=normalizeSdoTitle(item.section);
 if(/самопровер|тренировоч|подготовк|методич|домашн|вебинар|лекция|материалы для/.test(title))return '';
 if(/(?:^| )мтк(?: |\d|$)|контрольная(?: |$)|рубежный контроль|мероприятие текущего контроля/.test(title))return 'confirmed';
 if((url.includes('/mod/quiz/')||/тест|проверочн/.test(title))&&/текущего контроля|текущий контроль|рубежный контроль|балльно рейтингов/.test(section) ||
    /комплексная работа/.test(title))return 'suggested';
 return '';
}
function controlBadge(item){
 const level=moodleControl(item);
 return level==='confirmed'?(item.controlDecision==='confirmed'?'МТК · отмечено вами':'МТК · найдено в СДО'):level==='suggested'?'Возможно МТК':'';
}
function cleanSdoProfile(value){
 if(!value||typeof value!=='object')return {items:[],attachments:{}};
 const items=[],ids=new Set(),links=new Set();
 for(const input of (Array.isArray(value.items)?value.items:[]).slice(0,sdoCatalogLimit)){
  if(!input||typeof input.id!=='string'||!sdoRecordId.test(input.id)||ids.has(input.id))continue;
  const url=canonicalSdoLink(input.url);
  const document=sdoDocumentId.test(input.id);
  if(document?!!url:!url||links.has(url))continue;
  const title=typeof input.title==='string'?input.title.trim().slice(0,180):'';
  if(!title)continue;
  const courseUrl=url.includes('/course/view.php?');
  const courseId=typeof input.courseId==='string'&&/^sdo_[a-f0-9]{32}$/.test(input.courseId)?input.courseId:'';
  items.push({id:input.id,title,url,document,courseId,
   assignmentId:typeof input.assignmentId==='string'&&/^sdo_[a-f0-9]{32}$/.test(input.assignmentId)?input.assignmentId:'',
   moodleCourse:canonicalSdoLink(input.moodleCourse).includes('/course/view.php?')?canonicalSdoLink(input.moodleCourse):'',
   sourceId:typeof input.sourceId==='string'&&/^sdo_[a-f0-9]{32}$/.test(input.sourceId)?input.sourceId:'',
   source:input.source==='portal'?'portal':'manual',
   kind:courseUrl?'course':Object.hasOwn(sdoKinds,input.kind)&&input.kind!=='course'?input.kind:'other',
   description:typeof input.description==='string'?input.description.trim().slice(0,1000):'',
   section:typeof input.section==='string'?input.section.trim().slice(0,100):'',
   discipline:sdoDiscipline(input.discipline),disciplineEdited:input.disciplineEdited===true,favorite:!!input.favorite,
   ...(['submitted','draft'].includes(input.submission)?{submission:input.submission}:{}),
   ...(input.scannedEmpty===true?{scannedEmpty:true}:{}),
   ...(['confirmed','rejected'].includes(input.controlDecision)?{controlDecision:input.controlDecision}:{}),
   ...Object.fromEntries(['opensAt','closesAt','dueAt'].filter(k=>typeof input[k]==='string'&&/^\d{4}-\d\d-\d\dT/.test(input[k])&&/(Z|[+-]\d\d:\d\d)$/.test(input[k])&&Number.isFinite(Date.parse(input[k]))).map(k=>[k,new Date(input[k]).toISOString()])),
   extension:sdoFilesTypes.has(input.extension)?input.extension:'',
   size:Number.isSafeInteger(input.size)&&input.size>0&&input.size<=104857600?input.size:0,
   updated:Number.isSafeInteger(input.updated)&&input.updated>=0?input.updated:0});
  ids.add(input.id);
  if(url)links.add(url);
 }
 const attachments={};
 if(value.attachments&&typeof value.attachments==='object'){
  for(const [key,list] of Object.entries(value.attachments).slice(0,500)){
   if(!/^work_[a-zA-Z0-9_-]{1,100}$/.test(key)||!Array.isArray(list))continue;
   const valid=[...new Set(list.filter(id=>typeof id==='string'&&sdoRecordId.test(id)&&ids.has(id)))].slice(0,50);
   if(valid.length)attachments[key]=valid;
  }
 }
 const byId=new Map(items.map(item=>[item.id,item]));
 const coursesByUrl=new Map(items.filter(item=>item.kind==='course').map(item=>[item.url,item.id]));
 const repaired=items.map(item=>{
  if(item.kind==='course'||item.source!=='portal')return item;
  const parent=byId.get(item.assignmentId);
  const direct=coursesByUrl.get(item.moodleCourse);
  const parentCourse=byId.get(parent?.courseId);
  const current=byId.get(item.courseId);
  const courseId=direct||(current?.kind!=='course'&&parentCourse?.kind==='course'?parentCourse.id:item.courseId);
  return courseId!==item.courseId?{...item,courseId}:item;
 });
 return {items:repairLegacySdoCourseLinks(repaired),attachments};
}
function mergeSdoProfiles(current,incoming,allowedTaskIds){
 const saved=cleanSdoProfile(current),copy=cleanSdoProfile(incoming);
 const incomingByUrl=new Map(copy.items.filter(item=>item.controlDecision).map(item=>[item.url,item.controlDecision]));
 const items=[...saved.items.map(item=>!item.controlDecision&&incomingByUrl.has(item.url)?
  {...item,controlDecision:incomingByUrl.get(item.url)}:item),...copy.items];
 const attachments={...saved.attachments};
 const currentIds=new Map(saved.items.filter(item=>item.url).map(item=>[item.url,item.id]));
 const remap=new Map(copy.items.filter(item=>currentIds.has(item.url)).map(item=>[item.id,currentIds.get(item.url)]));
 for(const [task,list] of Object.entries(copy.attachments)){
  if(allowedTaskIds.has(task))attachments[task]=[...new Set([...(attachments[task]||[]),...list.map(id=>remap.get(id)||id)])];
 }
 return cleanSdoProfile({items:items.map(item=>({...item,courseId:remap.get(item.courseId)||item.courseId,
  sourceId:remap.get(item.sourceId)||item.sourceId,
  assignmentId:remap.get(item.assignmentId)||item.assignmentId})),attachments});
}

function normalizeSdoTitle(value){
 return String(value||'').toLocaleLowerCase('ru').replaceAll('ё','е')
  .replace(/[^\p{L}\p{N}]+/gu,' ').trim();
}
function repairLegacySdoCourseLinks(items){
 const batches=new Map();
 for(const item of items){
  if(item.kind!=='course'||item.source!=='portal'||item.disciplineEdited||!item.updated||!item.discipline)continue;
  const key=JSON.stringify([item.updated,item.discipline.term,item.discipline.id||normalizeSdoTitle(item.discipline.name)]);
  const batch=batches.get(key)||[];
  batch.push(item);
  batches.set(key,batch);
 }
 const affected=new Set();
 for(const batch of batches.values()){
  const mismatches=new Set(batch.filter(item=>{
   const title=normalizeSdoTitle(item.title);
   const subject=normalizeSdoTitle(item.discipline.name);
   return title!==subject&&!title.startsWith(subject+' ');
  }).map(item=>normalizeSdoTitle(item.title)));
  // The legacy bulk import reused both the timestamp and the active discipline.
  if(mismatches.size>=2)for(const item of batch)affected.add(item.id);
 }
 return items.map(item=>affected.has(item.id)?{...item,discipline:null}:item);
}

function inferSdoDiscipline(title,courses){
 const name=normalizeSdoTitle(title);
 const matches=[];
 for(const raw of courses){
  const course=sdoDiscipline(raw);
  if(!course)continue;
  const subject=normalizeSdoTitle(course.name);
  if(subject.length>=4&&(name===subject||name.startsWith(subject+' ')))matches.push({course,len:subject.length});
 }
 if(!matches.length)return null;
 matches.sort((a,b)=>b.len-a.len);
 const best=matches[0];
 for(const match of matches){
  if(match.len!==best.len)break;
  if(!sameSdoDiscipline(best.course,match.course))return null;
 }
 return best.course;
}

const sdoDisplaySuffixes={folder:/\s+Папка$/i,assignment:/\s+Задание$/i,quiz:/\s+Тест$/i,forum:/\s+Форум$/i,page:/\s+Страница$/i,material:/\s+Файл$/i};
function sdoDisplayTitle(title,kind,portal){
 const pattern=sdoDisplaySuffixes[kind];
 return portal&&pattern?title.replace(pattern,'').trim()||title:title;
}
function readableSdoFile(title){
 return title.replace(/\.[a-z0-9]{2,6}$/i,'').replace(/_/g,' ').replace(/\s+/g,' ').trim()||title;
}
