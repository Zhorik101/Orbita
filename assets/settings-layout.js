// Move the existing controls so their event handlers and saved values stay intact.
function organizeSettings(){
 const layout=document.querySelector('#settings-page .settings-layout');
 const intro=layout?.querySelector('.settings-intro');
 const about=layout?.querySelector('.settings-about');
 if(!intro||!about)return;
 const calendarButton=layout.querySelector('#configure-auto-calendar');
 const studyCard=layout.querySelector('#settings-group')?.closest('.settings-section');
 const calendarCard=calendarButton?.closest('.settings-section');
 if(studyCard&&calendarCard&&calendarCard!==studyCard){
  studyCard.append(calendarButton);
  calendarCard.remove();
 }
 intro.querySelector('p')?.remove();
 const sections=[...layout.children].filter(node=>node!==intro&&node!==about);
 const universityHeading=sections.find(node=>node.querySelector('#settings-group'))?.querySelector('.settings-section-title h3');
 if(universityHeading)universityHeading.textContent='Группа и сервисы МИРЭА';
 const groups=[
  ['study','Учёба',['#settings-group']],
  ['appearance','Оформление',['#theme-options','#open-custom-theme','#launcher-icon-sync','#settings-edit-home']],
  ['notifications','Уведомления',['#changes-push-enabled','#lesson-reminder-enabled','#daily-work-enabled','#completion-sound']],
  ['data','Данные и справка',['#profile-export']]
 ];
 const navigation=document.createElement('div');
 navigation.className='settings-section-index';
 navigation.setAttribute('role','tablist');
 navigation.setAttribute('aria-label','Разделы настроек');
 const tabs=[];
 function selectTab(index,focus=false){
  tabs.forEach(({button,group},i)=>{
   button.setAttribute('aria-selected',String(i===index));
   button.tabIndex=i===index?0:-1;
   group.hidden=i!==index;
  });
  if(focus)tabs[index].button.focus({preventScroll:true});
 }
 intro.after(navigation);
 for(const [key,label,selectors] of groups){
  const matches=selectors.map(selector=>sections.find(node=>node.querySelector(selector)));
  const nodes=[...new Set(matches.filter(Boolean))];
  if(!nodes.length&&key!=='data')continue;
  const group=document.createElement('section');
  group.className='settings-category';
  group.id='settings-category-'+key;
  const button=document.createElement('button');
  button.type='button';
  button.id=group.id+'-tab';
  button.textContent=label;
  button.setAttribute('role','tab');
  button.setAttribute('aria-controls',group.id);
  group.setAttribute('role','tabpanel');
  group.setAttribute('aria-labelledby',button.id);
  const index=tabs.length;
  tabs.push({button,group});
  button.onclick=()=>selectTab(index);
  button.onkeydown=event=>{
   const count=tabs.length;
   const next={ArrowLeft:(index+count-1)%count,ArrowRight:(index+1)%count,Home:0,End:count-1}[event.key];
   if(next===undefined)return;
   event.preventDefault();selectTab(next,true);
  };
  navigation.append(button);
  group.append(...nodes);
  about.before(group);
  for(const node of nodes)sections.splice(sections.indexOf(node),1);
  if(key==='data')group.append(...sections);
 }
 selectTab(0);
}
organizeSettings();

function installSettingsEasterEgg(){
 const label=document.querySelector('#settings-page .settings-about > b');
 if(!label)return;
 const trigger=document.createElement('button');
 trigger.type='button';
 trigger.className='settings-orbita-mark';
 trigger.textContent='Орбита';
 const version=label.querySelector('span');
 label.firstChild?.remove();
 label.prepend(trigger);
 let taps=0,previousTap=null,egg=null;
 function discard(){
  if(egg?.isConnected)egg.remove();
  egg=null;
 }
 trigger.addEventListener('click',()=>{
  if(egg)return;
  const now=performance.now();
  taps=previousTap!==null&&now-previousTap<=1000?taps+1:1;
  previousTap=now;
  if(taps!==7)return;
  taps=0;
  previousTap=null;
  const still=matchMedia('(prefers-reduced-motion: reduce)').matches;
  const bubble=document.createElement('span');
  bubble.className='settings-orbita-egg';
  const image=new Image();
  image.alt='';
  image.src='easter-egg/tole-tole'+(still?'-still.png':'.gif');
  bubble.append(image);
  label.insertBefore(bubble,version||null);
  egg=bubble;
  setTimeout(()=>{
   if(egg!==bubble)return;
   if(still){discard();return}
   bubble.classList.add('settings-orbita-egg-leaving');
   bubble.addEventListener('animationend',event=>{
    if(event.target===bubble&&event.animationName==='settings-orbita-out')discard();
   });
   setTimeout(()=>{if(egg===bubble)discard()},700);
  },8000);
 });
}
installSettingsEasterEgg();
