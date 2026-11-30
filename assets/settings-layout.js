// Move the existing controls so their event handlers and saved values stay intact.
function organizeSettings(){
 const layout=document.querySelector('#settings-page .settings-layout');
 const intro=layout?.querySelector('.settings-intro');
 const about=layout?.querySelector('.settings-about');
 if(!intro||!about)return;
 const sections=[...layout.children].filter(node=>node!==intro&&node!==about);
 const universityHeading=sections.find(node=>node.querySelector('#settings-group'))?.querySelector('.settings-section-title h3');
 if(universityHeading)universityHeading.textContent='Группа и сервисы МИРЭА';
 const groups=[
  ['study','Учёба',['#settings-group','#configure-auto-calendar']],
  ['appearance','Оформление',['#theme-options','#open-custom-theme','#launcher-icon-sync','#settings-edit-home']],
  ['notifications','Уведомления',['#changes-push-enabled','#lesson-reminder-enabled','#daily-work-enabled','#completion-sound']],
  ['data','Данные и справка',['#profile-export']]
 ];
 const navigation=document.createElement('nav');
 navigation.className='settings-section-index';
 navigation.setAttribute('aria-label','Разделы настроек');
 intro.after(navigation);
 for(const [key,label,selectors] of groups){
  const matches=selectors.map(selector=>sections.find(node=>node.querySelector(selector)));
  const nodes=[...new Set(matches.filter(Boolean))];
  if(!nodes.length&&key!=='data')continue;
  const group=document.createElement('section');
  group.className='settings-category';
  group.id='settings-category-'+key;
  const title=document.createElement('h3');
  title.id=group.id+'-label';
  title.textContent=label;
  title.tabIndex=-1;
  group.setAttribute('aria-labelledby',title.id);
  const link=document.createElement('a');
  link.href='#'+group.id;
  link.textContent=label;
  link.onclick=event=>{
   event.preventDefault();
   title.focus({preventScroll:true});
   group.scrollIntoView({block:'start'});
  };
  navigation.append(link);
  group.append(title,...nodes);
  about.before(group);
  for(const node of nodes)sections.splice(sections.indexOf(node),1);
  if(key==='data')group.append(...sections);
 }
}
organizeSettings();
