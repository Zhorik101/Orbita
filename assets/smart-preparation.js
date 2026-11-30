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
   <label><input type="checkbox" data-smart-select="${safe(item.id)}"${selected.has(item.id)?' checked':''}>
   <span><b>${safe(item.title)}</b><small>${safe(sdoKinds[item.kind]||'Материал')} · ${safe(row.source)} · ${local}</small>
   <small class="smart-reason">${safe(row.reasons.slice(0,2).join('. '))}</small></span></label>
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
 .smart-control{width:100%;text-align:left;margin:10px 0;padding:10px;border-radius:12px;background:var(--accent-soft);color:var(--accent)}.smart-preparation-item{padding:10px 0;border-top:1px solid var(--line)}
 .smart-preparation-item>label{display:flex;gap:9px;align-items:flex-start}.smart-preparation-item>label>span{flex:1;min-width:0}.smart-preparation-item b{font-size:12px;overflow-wrap:anywhere}.smart-reason{line-height:1.45!important}
 .smart-preparation-item>div{display:flex;gap:7px;align-items:center;margin:6px 0 0 28px}.smart-preparation-item button{font-size:10px;min-height:32px}.smart-confidence{font-size:9px;padding:3px 6px;border-radius:8px;background:var(--line)}.smart-confidence.high{color:#26734d}.smart-confidence.low{color:var(--muted)}
 `;document.head.append(style);
})();
