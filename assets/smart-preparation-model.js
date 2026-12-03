(function(root,factory){
 const api=factory();
 if(typeof module==='object'&&module.exports)module.exports=api;
 if(root)root.SmartPreparationModel=api;
})(typeof window!=='undefined'?window:globalThis,function(){
 'use strict';
 const MAX_SCORE=195;
 const typeWords={
  lecture:['лекция','lecture'],lab:['лабораторная','лабораторн','лр'],
  practice:['практическая','практическ','пр'],assignment:['задание','работа'],
  quiz:['тест','контрольная','кр'],material:['методич','указания','материал']
 };
 const kindMap={лабораторная:'lab',практическая:'practice',контрольная:'quiz',тест:'quiz',лекция:'lecture'};
 function text(value){return String(value||'').toLocaleLowerCase('ru').replaceAll('ё','е')
  .replace(/\.[a-z0-9]{2,6}$/i,'').replace(/[_–—-]+/g,' ').replace(/[()[\]{}№#]/g,' ')
  .replace(/\b0+(\d+)\b/g,'$1').replace(/[^\p{L}\p{N}]+/gu,' ').trim()}
 function words(value){return new Set(text(value).split(' ').filter(word=>word.length>1))}
 function numberOf(value){
  const normalized=text(value),patterns=[
   /(?:лабораторн\w*|практическ\w*|лекци\w*|lecture|работ\w*|тест\w*|контрольн\w*|\bлр\b|\bпр\b|\bкр\b)\s*(\d{1,3})\b/,
   /\b(\d{1,3})\b/
  ];
  for(const pattern of patterns){const match=normalized.match(pattern);if(match)return Number(match[1])}
  return null;
 }
 function numbersOf(value){
  const result=new Set(),source=String(value||'');
  for(const match of source.matchAll(/\b(\d{1,3})\s*[-–—]\s*(\d{1,3})\b/g)){
   const from=Number(match[1]),to=Number(match[2]);
   if(to>=from&&to-from<=30)for(let value=from;value<=to;value++)result.add(value);
  }
  for(const number of source.match(/\b\d{1,3}\b/g)||[])result.add(Number(number));
  return result;
 }
 function materialType(item){
  if(['lecture','lab','practice','assignment','quiz'].includes(item?.kind))return item.kind;
  const value=text([item?.title,item?.section].join(' '));
  for(const [kind,list] of Object.entries(typeWords))if(list.some(word=>value.includes(word)))return kind;
  return item?.kind==='material'?'material':'other';
 }
 function contextType(context){
  const value=text([context?.kind,context?.type,context?.title].join(' '));
  for(const [word,kind] of Object.entries(kindMap))if(value.includes(word))return kind;
  return '';
 }
 function discipline(value){
  if(!value)return null;
  if(typeof value==='string')return {id:'',name:value,term:null};
  const name=String(value.name||value.courseName||value.subject||'').trim();
  if(!name&&!value.id&&!value.courseId)return null;
  return {id:String(value.courseId||value.id||''),name,term:Number.isInteger(value.term)?value.term:null};
 }
 function disciplineMatch(target,actual,confirmed){
  target=discipline(target);actual=discipline(actual);
  if(confirmed)return {ok:true,strong:true,reason:'Связь с дисциплиной подтверждена пользователем'};
  if(!target||!actual)return {ok:true,strong:false};
  if(target.term&&actual.term&&target.term!==actual.term)return {ok:false};
  if(target.id&&actual.id)return target.id===actual.id
   ?{ok:true,strong:true,reason:'Совпадают курс и семестр'}:{ok:false};
  const a=text(target.name),b=text(actual.name);
  if(a&&b&&a===b)return {ok:true,strong:true,reason:'Совпадает дисциплина'};
  if(!a||!b)return {ok:true,strong:false};
  const aw=words(a),bw=words(b),common=[...aw].filter(word=>bw.has(word));
  const ratio=common.length/Math.max(aw.size,bw.size,1);
  return ratio>=0.75?{ok:true,strong:false,ambiguous:true,reason:'Названия дисциплин похожи'}:{ok:false};
 }
 function dateDays(a,b){
  const left=Date.parse(a?String(a).slice(0,10)+'T12:00:00Z':'');
  const right=Date.parse(b?String(b).slice(0,10)+'T12:00:00Z':'');
  return Number.isFinite(left)&&Number.isFinite(right)?Math.round((left-right)/86400000):null;
 }
 function tokensOverlap(a,b){
  const left=words(a),right=words(b);let count=0;
  for(const word of left)if(word.length>=4&&right.has(word))count++;
  return count;
 }
 function relationKey(context){return context?.workId?'task:'+context.workId:context?.id?'event:'+context.id:context?.uid?'lesson:'+context.uid:''}
 function preferencesFor(preferences,context,item){
  const relations=Array.isArray(preferences?.relations)?preferences.relations:[];
  const key=relationKey(context);
  return relations.find(row=>row&&row.context===key&&row.materialId===item.id)||null;
 }
 function cleanPreferences(value){
  const relations=[],seen=new Set();
  for(const row of (Array.isArray(value?.relations)?value.relations:[]).slice(-500)){
   if(!row||!['confirm','reject'].includes(row.value)||typeof row.context!=='string'||typeof row.materialId!=='string')continue;
   const key=row.context+'\0'+row.materialId;if(seen.has(key))continue;seen.add(key);
   relations.push({context:row.context.slice(0,180),materialId:row.materialId.slice(0,180),value:row.value,
    updated:Number.isSafeInteger(row.updated)?row.updated:0});
  }
  const review=value?.review&&typeof value.review==='object'?Object.fromEntries(Object.entries(value.review).slice(-500)
   .filter(([key,status])=>typeof key==='string'&&['viewed','study','irrelevant'].includes(status))):{};
  return {relations,review};
 }
 function relatedControls(context,events,now){
  const target=discipline(context),today=new Date(now||Date.now()).toISOString().slice(0,10);
  return (Array.isArray(events)?events:[]).filter(event=>{
   if(!event||event.status==='completed'||event.status==='review')return false;
   if(event.date&&event.date<today)return false;
   if(context?.workId&&event.taskId===context.workId)return true;
   return disciplineMatch(target,event,false).ok;
  }).map(event=>{
   let priority=context?.workId&&event.taskId===context.workId?100:0;
   const days=dateDays(event.date,context?.dueISO||context?.date||today);
   if(days===0)priority+=70;else if(days!==null&&days>=0&&days<=7)priority+=50;else if(days!==null&&days<=14)priority+=30;
   if(tokensOverlap(event.title,[context?.title,context?.kind,context?.number].join(' ')))priority+=20;
   return {...event,priority};
  }).sort((a,b)=>b.priority-a.priority);
 }
 function recommendMaterials(context={},schedule=[],tasks=[],controlEvents=[],catalog=[],preferences={},helpers={}){
  const target=discipline(context),confirmedIds=new Set(context.fileIds||[]),seen=new Set(),out=[];
  const controls=relatedControls(context,controlEvents,helpers.now);
  const linkedControl=controls.find(event=>event.taskId&&event.taskId===context.workId)||
   (context.id&&controlEvents.find(event=>event.id===context.id));
  const mtkContext=context.isControlContext===true||!!linkedControl;
  const wantedNumber=Number(context.number)||numberOf([context.kind,context.title].join(' '));
  const noteNumbers=numbersOf(linkedControl?.notes||context.notes);
  const wantedType=contextType(context),contextDate=context.dueISO||context.date;
  for(const item of Array.isArray(catalog)?catalog:[]){
   if(!item||!item.id||seen.has(item.id)||item.deleted||item.unavailable||item.kind==='course'||item.kind==='forum')continue;
   if(mtkContext){
    const fileKind=['material','lecture','lab','practice'].includes(item.kind);
    const realFile=!!(item.document||item.extension||String(item.url||'').includes('/pluginfile.php/'));
    if(!fileKind||!realFile)continue;
   }
   seen.add(item.id);
   const pref=preferencesFor(preferences,context,item);
   if(pref?.value==='reject'&&!pref.updatedEvidence)continue;
   const itemDiscipline=helpers.disciplineOf?helpers.disciplineOf(item):item.discipline;
   const courseConfirmed=pref?.value==='confirm'||confirmedIds.has(item.id);
   const match=disciplineMatch(target,itemDiscipline,courseConfirmed);
   if(!match.ok)continue;
   let score=0;const reasons=[],sources=[];let confirmed=false;
   if(match.strong){score+=30;reasons.push(match.reason);sources.push(courseConfirmed?'Пользователь':'Каталог СДО');confirmed=courseConfirmed}
   else if(match.ambiguous){score+=6;reasons.push(match.reason);sources.push('Метаданные')}
   if(pref?.value==='confirm'){score+=35;reasons.unshift('Ранее подтверждено пользователем');sources.push('Пользователь');confirmed=true}
   if(item.assignmentId&&(item.assignmentId===context.assignmentId||item.url===context.sdoUrl)){score+=30;reasons.push('Материал из связанного задания Moodle');sources.push('СДО')}
   const itemNumber=numberOf([item.title,item.section].join(' '));
   if(wantedNumber!==null&&itemNumber===wantedNumber){score+=20;reasons.push('Совпадает номер '+wantedNumber)}
   else if(itemNumber!==null&&noteNumbers.has(itemNumber)){score+=15;reasons.push('Номер '+itemNumber+' указан в заметке МТК');sources.push('Заметка пользователя')}
   const itemType=materialType(item);
   if(wantedType&&itemType===wantedType){score+=15;reasons.push('Совпадает тип материала')}
   const overlap=tokensOverlap([context.title,context.notes,linkedControl?.title,linkedControl?.notes].join(' '),[item.title,item.section,item.description].join(' '));
   if(overlap){score+=Math.min(15,overlap*5);reasons.push('Совпадают слова из названия или заметки');sources.push(linkedControl?.notes?'Заметка пользователя':'Метаданные')}
   if(linkedControl&&item.assignmentId&&item.assignmentId===linkedControl.assignmentId){score+=30;reasons.push('Прямая связь с МТК');confirmed=true}
   const nearby=(Array.isArray(schedule)?schedule:[]).some(lesson=>{
    if(lesson?.cancelled||lesson?.hidden)return false;
    if(!disciplineMatch(target,{name:lesson.title,term:lesson.term},false).ok)return false;
    const days=dateDays(lesson.date,contextDate);return days!==null&&days>=-14&&days<=3;
   });
   if(nearby){score+=10;reasons.push('Есть занятие по дисциплине рядом со сроком')}
   if(mtkContext){
    const direct=pref?.value==='confirm'||!!(item.assignmentId&&
     (item.assignmentId===context.assignmentId||item.assignmentId===linkedControl?.assignmentId));
    const topical=wantedNumber!==null&&itemNumber===wantedNumber||noteNumbers.has(itemNumber)||
     overlap>0;
    if(!direct&&!topical)continue;
   }
   if(!score||(!match.strong&&!courseConfirmed&&score<30))continue;
   const normalized=Math.min(100,Math.round(score/MAX_SCORE*100));
   const evidence=[match.strong,pref?.value==='confirm',item.assignmentId===context.assignmentId,wantedNumber!==null&&itemNumber===wantedNumber,wantedType&&itemType===wantedType].filter(Boolean).length;
   const confidence=confirmed||normalized>=32&&evidence>=3?'high':normalized>=25&&evidence>=2?'medium':'low';
   if(confidence==='low'&&itemType==='lecture'&&linkedControl)reasons.push('Лекция предшествует контрольной; связь с темой не подтверждена');
   out.push({id:item.id,material:item,score:normalized,rawScore:score,confidence,reasons:[...new Set(reasons)],
    source:[...new Set(sources)].join(', ')||'Сохранённый каталог',local:!!(helpers.isLocal?.(item)||item.local),
    downloadable:!!(item.url&&!item.local),confirmed,materialType:itemType});
  }
  return {materials:out.sort((a,b)=>b.rawScore-a.rawScore||a.material.title.localeCompare(b.material.title,'ru')),
   controlEvents:controls.slice(0,5),relatedTasks:(Array.isArray(tasks)?tasks:[]).filter(task=>!task.done&&disciplineMatch(target,task,false).ok),generatedAt:Date.now()};
 }
 function activityMaterials(activity,catalog,preferences,helpers={}){
  const files=[],seen=new Set(),byId=new Map(catalog.map(row=>[row.id,row]));
  const key='event:'+activity.id;
  const terms=words([activity.title,activity.description].join(' '));
  const stop=/^(работ|контрольн|подготов|материал|задан|тест|методич|лекци|практ|комплексн)/;
  const topic=[...terms].filter(word=>word.length>=4&&!stop.test(word));
  for(const item of catalog){
   const source=byId.get(item.sourceId)||item;
   if(seen.has(source.id)||source.deleted||source.unavailable)continue;
   if(!(source.document?helpers.isLocal?.(source):/\/pluginfile\.php\/|\/mod\/resource\/view\.php\?/.test(source.url)))continue;
   if(source.courseId&&activity.courseId&&source.courseId!==activity.courseId)continue;
   const actual=helpers.disciplineOf?.(source),target=helpers.disciplineOf?.(activity);
   if(target&&actual&&!disciplineMatch(target,actual,false).ok)continue;
   const parent=byId.get(source.assignmentId),direct=source.assignmentId===activity.id;
   const folder=parent?.kind==='folder'&&parent.assignmentId===activity.id;
   if(!direct&&!folder&&(!activity.courseId||activity.courseId!==source.courseId))continue;
   const pref=preferences?.relations?.find(row=>row.context===key&&row.materialId===source.id)?.value;
   if(pref==='reject')continue;
   const sameSection=activity.section&&source.section===activity.section;
   const number=numberOf(activity.title);
   const thematic=topic.some(t=>words(source.title).has(t))||number!==null&&numberOf(source.title)===number;
   const lessonMatch=helpers.lessons?.some(lesson=>!lesson.cancelled&&activity.courseId===source.courseId&&target?.name&&
    text(lesson.subject||lesson.title)===text(target.name)&&lesson.date<=helpers.date&&
    numberOf(lesson.type||lesson.title)!==null&&numberOf(lesson.type||lesson.title)===numberOf(source.title)&&
    contextType({type:lesson.type})===materialType(source));
   const tier=direct?6:folder?5:pref==='confirm'?4:sameSection?3:thematic?2:lessonMatch?1:0;
   if(!tier)continue;
   const reason=['','Предположительно по расписанию','Предположительно по теме или номеру','Материал раздела','Подтверждённая связь с МТК','Документ из папки задания','Файл из задания СДО'][tier];
   seen.add(source.id);files.push({id:source.id,material:source,score:tier,source:reason,reasons:[reason],
    confidence:tier>=4?'high':tier===3?'medium':'low',local:!!helpers.isLocal?.(source)});
  }
  return files.sort((a,b)=>b.score-a.score||a.material.title.localeCompare(b.material.title,'ru'));
 }
 return {activityMaterials,MAX_SCORE,normalizeText:text,extractNumber:numberOf,materialType,disciplineMatch,relatedControls,recommendMaterials,cleanPreferences};
});
