// Explainable, local-only preparation suggestions. No network request is made here.
(function(){
 const model=window.SmartPreparationModel;
 if(!model)return;
 const confidenceLabel={high:'Высокая',medium:'Средняя',low:'Низкая'};
 const preparationState=()=>state.smartPreparation||(state.smartPreparation={relations:[],review:{}});
 const disciplineOf=item=>typeof sdoDisciplineOf==='function'?sdoDisciplineOf(item):item.discipline;
 const localCopy=item=>typeof studyLocalCopy==='function'?studyLocalCopy(item):null;
 function scheduleWindow(context){
  if(typeof officialLessons!=='function'||!state.officialGroup)return [];
  const center=context.dueISO||context.date||dateKey(new Date()),start=new Date(center+'T12:00:00');
  const rows=[];
  for(let offset=-14;offset<=3;offset++){
   const date=new Date(start);date.setDate(date.getDate()+offset);
   for(const lesson of officialLessons(state.pinnedGroup||state.officialGroup,date))rows.push({...lesson,date:dateKey(date)});
  }
  return rows;
 }
 function calculate(context){
  return model.recommendMaterials(context,scheduleWindow(context),state.tasks,state.controlEvents,state.sdo.items,
   preparationState(),{disciplineOf,isLocal:item=>!!localCopy(item)});
 }
 function nearestHomeContext(){
  const target=state.pinnedGroup||state.officialGroup;
  if(typeof officialLessons==='function'&&target){
   const today=new Date();today.setHours(12,0,0,0);
   for(let offset=0;offset<=14;offset++){
    const date=new Date(today);date.setDate(date.getDate()+offset);
    const nowMinutes=today.getHours()*60+today.getMinutes();
    const lesson=officialLessons(target,date).find(row=>{
     if(row.cancelled||row.hidden)return false;
     if(offset!==0||!row.end)return true;
     const [hours,minutes]=row.end.split(':').map(Number);
     return Number.isFinite(hours)&&Number.isFinite(minutes)&&hours*60+minutes>nowMinutes;
    });
    if(lesson)return {...lesson,uid:lesson.uid||[dateKey(date),lesson.start,lesson.title,lesson.type].join(':'),
     subject:lesson.title,date:dateKey(date),type:lesson.type,homeKind:'lesson'};
   }
  }
  const task=(state.tasks||[]).filter(row=>!row.done).sort((a,b)=>
   (a.dueISO||'9999-12-31').localeCompare(b.dueISO||'9999-12-31'))[0];
  return task?{...task,title:task.text,homeKind:'task'}:null;
 }
 function openMaterial(item){
  const copy=item&&localCopy(item);
  if(copy)window.OrbitaAndroid?.openSdoFile?.(copy.id);
  else if(item?.url)window.OrbitaAndroid?.openSdoPortal?.(item.url);
 }
 window.paintSmartPreparationHome=root=>{
  const context=nearestHomeContext();
  if(!context){
   root.innerHTML='<div class="section-title"><h2>Автоподготовка</h2></div><p>Добавь расписание или учебную задачу — Орбита предложит материалы.</p>';
   return;
  }
  const result=calculate(context),rows=result.materials.slice(0,3);
  const date=context.date||context.dueISO||'';
  root.innerHTML=`<div class="section-title"><div><h2>Автоподготовка</h2><small>${safe(context.homeKind==='lesson'?'Ближайшая пара':'Ближайшая задача')}</small></div><span class="smart-confidence ${rows[0]?.confidence||'low'}">${rows.length?rows.length+' мат.':'Нет материалов'}</span></div>
   <button type="button" class="home-preparation-context" data-home-preparation-open><b>${safe(context.subject||context.title||'Учёба')}</b><small>${safe(context.title||context.kind||'')}${date?' · '+safe(date):''}</small></button>
   <div class="home-preparation-materials">${rows.map(row=>`<button type="button" data-home-material="${safe(row.id)}"><span>${safe(row.material.title)}</span><small>${safe(row.reasons[0]||'Подходит по дисциплине')}</small></button>`).join('')||'<p>Пока нет подходящих материалов в сохранённом каталоге СДО.</p>'}</div>
   <div class="work-chips"><button type="button" data-home-preparation-all>${rows.length?'Открыть подборку':'Открыть СДО'}</button></div>`;
  root.querySelectorAll('[data-home-material]').forEach(button=>button.onclick=()=>openMaterial(
   state.sdo.items.find(item=>item.id===button.dataset.homeMaterial)));
  root.querySelector('[data-home-preparation-open]').onclick=()=>{
   if(context.homeKind==='task'&&context.workId)addTask(null,{workId:context.workId});
   else showPage('pairs');
  };
  root.querySelector('[data-home-preparation-all]').onclick=()=>{
   if(!rows.length){window.openSdo?.();return}
   modal('<h2>Автоподготовка</h2><p>'+safe(context.subject||context.title||'Учёба')+'</p><div id="smart-home-full"></div>');
   window.appendSmartPreparation($('#smart-home-full'),context,{workId:context.workId||''});
  };
 };
 function remember(context,id,value){
  const prefs=preparationState(),key=context.workId?'task:'+context.workId:context.id?'event:'+context.id:context.uid?'lesson:'+context.uid:'';
  if(!key)return;
  prefs.relations=prefs.relations.filter(row=>!(row.context===key&&row.materialId===id));
  prefs.relations.push({context:key,materialId:id,value,updated:Date.now()});
  prefs.relations=prefs.relations.slice(-500);
  save();
 }
 function card(row,selected,context){
  const item=row.material,local=row.local?'Скачан':'Доступен в СДО';
  return `<article class="smart-preparation-item" data-smart-item="${safe(item.id)}">
   <div class="smart-item-main"><input type="checkbox" aria-label="Выбрать ${safe(item.title)}" data-smart-select="${safe(item.id)}"${selected.has(item.id)?' checked':''}>
   <div class="smart-item-copy"><b>${safe(item.title)}</b><small>${safe(sdoKinds[item.kind]||'Материал')} · ${safe(row.source)} · ${local}</small>
   <small class="smart-reason">${safe(row.reasons.slice(0,2).join('. '))}</small></div></div>
   <div><span class="smart-confidence ${row.confidence}">${confidenceLabel[row.confidence]}</span>
   <button type="button" data-smart-open="${safe(item.id)}">Открыть</button>
   <button type="button" data-smart-confirm="${safe(item.id)}">Подходит</button>
   <button type="button" data-smart-reject="${safe(item.id)}">Не подходит</button></div></article>`;
 }
 function bind(root,context,result,selected,onAttach,onRefresh){
  root.querySelectorAll('[data-smart-select]').forEach(input=>input.onchange=()=>input.checked?selected.add(input.dataset.smartSelect):selected.delete(input.dataset.smartSelect));
  root.querySelectorAll('[data-smart-open]').forEach(button=>button.onclick=()=>{
   const item=state.sdo.items.find(row=>row.id===button.dataset.smartOpen),copy=item&&localCopy(item);
   if(copy)window.OrbitaAndroid?.openSdoFile?.(copy.id);else if(item?.url)window.OrbitaAndroid?.openSdoPortal?.(item.url);
  });
  root.querySelectorAll('[data-smart-reject]').forEach(button=>button.onclick=()=>{remember(context,button.dataset.smartReject,'reject');onRefresh()});
  root.querySelectorAll('[data-smart-confirm]').forEach(button=>button.onclick=()=>{remember(context,button.dataset.smartConfirm,'confirm');onRefresh()});
  root.querySelector('[data-smart-attach]')?.addEventListener('click',()=>onAttach([...selected]));
  root.querySelector('[data-smart-all]')?.addEventListener('click',()=>{root.dataset.expanded=root.dataset.expanded==='true'?'false':'true';onRefresh()});
  root.querySelector('[data-smart-control]')?.addEventListener('click',()=>showControlEvent(result.controlEvents[0].id));
 }
 function paint(root,context,selected,onAttach){
  const result=calculate(context),limit=root.dataset.expanded==='true'?50:5,rows=result.materials.slice(0,limit);
  root.innerHTML=`<div class="smart-preparation-title"><div><h3>Подходящие материалы</h3><small>Локальный подбор по сохранённому каталогу</small></div></div>
   ${result.controlEvents.length?`<button type="button" class="smart-control" data-smart-control>Ближайшее МТК: ${safe(result.controlEvents[0].title)}${result.controlEvents[0].date?' · '+safe(result.controlEvents[0].date):''}</button>`:''}
   <div class="smart-preparation-list">${rows.map(row=>card(row,selected,context)).join('')||'<p>Пока нет подходящих материалов в сохранённом каталоге.</p>'}</div>
   <div class="work-chips"><button type="button" data-smart-attach${selected.size?'':' disabled'}>Скачать и прикрепить выбранное${selected.size?' · '+selected.size:''}</button>
   ${result.materials.length>5?'<button type="button" data-smart-all>'+(root.dataset.expanded==='true'?'Свернуть':'Показать все')+'</button>':''}</div>`;
  const refresh=()=>paint(root,context,selected,onAttach);
  bind(root,context,result,selected,onAttach,refresh);
  root.querySelectorAll('[data-smart-select]').forEach(input=>input.addEventListener('change',refresh,{once:true}));
 }
 window.mountSmartTaskPreparation=(anchor,getContext,fileIds,paintFiles)=>{
  const root=document.createElement('section');root.className='smart-preparation';anchor.after(root);
  const selected=new Set();let timer;
  const attach=ids=>{
   const draft=getContext(),queue=[];
   for(const id of ids){const item=state.sdo.items.find(row=>row.id===id);if(!item)continue;const copy=localCopy(item);if(copy)fileIds.add(copy.id);else queue.push(item.id)}
   paintFiles();draft.fileIds=[...fileIds];
   if(queue.length){draft.queue=queue;nextStudyDownload(draft)}else paint(root,getContext(),selected,attach);
  };
  const refresh=()=>{clearTimeout(timer);timer=setTimeout(()=>paint(root,getContext(),selected,attach),180)};
  refresh();return refresh;
 };
 window.appendSmartPreparation=(anchor,context,options={})=>{
  const root=document.createElement('section');root.className='smart-preparation';anchor.append(root);const selected=new Set();
  const attach=ids=>{
   if(options.workId){for(const id of ids)setSdoAttachment(options.workId,id);toast('Материалы прикреплены к задаче');return}
   toast('Создай или выбери задачу, чтобы прикрепить материалы.');
  };
  paint(root,context,selected,attach);
 };
 const style=document.createElement('style');style.textContent=`
 .smart-preparation{margin:16px 0;padding:14px;border:1px solid var(--line);border-radius:18px;background:color-mix(in srgb,var(--bg) 88%,var(--accent-soft))}
 .smart-preparation-title{display:flex;justify-content:space-between;gap:10px}.smart-preparation h3{font-size:14px;margin:0}.smart-preparation-title small,.smart-preparation-item small{display:block;color:var(--muted);font-size:10px;margin-top:3px}
 .smart-control{width:100%;text-align:left;margin:10px 0;padding:10px;border-radius:12px;background:var(--accent-soft);color:var(--accent)}.smart-preparation-item{width:100%;min-width:0;padding:12px 0;border-top:1px solid var(--line);overflow:hidden}
 .smart-item-main{display:flex!important;gap:10px!important;align-items:flex-start!important;width:100%;min-width:0;margin:0!important}.smart-item-main>input{display:block;flex:0 0 18px;width:18px!important;height:18px!important;min-width:18px!important;min-height:18px!important;margin:2px 0 0!important}.smart-item-copy{display:block!important;flex:1;min-width:0;margin:0!important}.smart-preparation-item b{display:block;font-size:12px;line-height:1.4;overflow-wrap:anywhere}.smart-reason{line-height:1.45!important}
 .smart-preparation-item>div:last-child{display:flex;flex-wrap:wrap;gap:7px;align-items:center;margin:8px 0 0 28px}.smart-preparation-item button{font-size:10px;min-height:32px}.smart-confidence{font-size:9px;padding:3px 6px;border-radius:8px;background:var(--line)}.smart-confidence.high{color:#26734d}.smart-confidence.low{color:var(--muted)}
 #smart-home-full{width:100%;min-width:0;box-sizing:border-box}#smart-home-full>.smart-preparation{width:100%;min-width:0;box-sizing:border-box;margin:8px 0}dialog:has(#smart-home-full){overflow-x:hidden}
 .home-preparation{padding:18px!important;min-height:180px!important}.home-preparation .section-title{align-items:flex-start}.home-preparation .section-title small{display:block;color:var(--muted);font-size:9px;margin-top:4px}.home-preparation-context{display:block;width:100%;text-align:left;padding:10px 0}.home-preparation-context b{display:block;font-size:13px}.home-preparation-context small{display:block;color:var(--muted);font-size:10px;margin-top:4px}.home-preparation-materials{display:grid;gap:6px}.home-preparation-materials>button{display:flex;justify-content:space-between;align-items:center;gap:10px;text-align:left;padding:9px 10px;border:1px solid var(--line);border-radius:11px}.home-preparation-materials>button span{font-size:11px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.home-preparation-materials>button small{font-size:8px;color:var(--muted);max-width:42%;text-align:right}.home-preparation-materials>p{font-size:10px;color:var(--muted);line-height:1.55}.home-preparation .work-chips{margin-top:8px}
 `;document.head.append(style);
 window.refreshSmartPreparationHome?.();
})();
