const assert=require('node:assert/strict');
const model=require('../assets/smart-preparation-model.js');

const material=(id,title,discipline,extra={})=>({
 id,title,kind:'file',url:'https://sdo.mirea.ru/pluginfile.php/'+id,
 discipline,...extra
});

{
 const context={subject:'Органическая химия',kind:'Практическая',number:'7',dueISO:'2026-12-08'};
 const catalog=[
  material('organic-7','Практическая работа №7.pdf',{name:'Органическая химия',term:3}),
  material('general-7','Практическая работа №7.pdf',{name:'Общая химия',term:3})
 ];
 const result=model.recommendMaterials(context,[],[],[],catalog,{},{
  disciplineOf:item=>item.discipline,now:'2026-12-01'
 });
 assert.deepEqual(result.materials.map(row=>row.id),['organic-7']);
 assert.equal(result.materials[0].materialType,'practice');
 assert.ok(result.materials[0].reasons.some(reason=>reason.includes('номер 7')));
}

{
 const context={subject:'Математический анализ',term:3,kind:'Лабораторная',number:'2'};
 const catalog=[
  material('term-3','Лабораторная работа 2.pdf',{name:'Математический анализ',term:3}),
  material('term-4','Лабораторная работа 2.pdf',{name:'Математический анализ',term:4})
 ];
 const result=model.recommendMaterials(context,[],[],[],catalog,{},{
  disciplineOf:item=>item.discipline
 });
 assert.deepEqual(result.materials.map(row=>row.id),['term-3']);
}

{
 const event={id:'mtk_1',courseName:'Органическая химия',title:'Контрольная №2',
  date:'2026-12-10',status:'planned',taskId:'work_1',notes:'Темы 5–7'};
 const context={workId:'work_1',subject:'Органическая химия',kind:'Подготовка',dueISO:'2026-12-09'};
 const catalog=[
  material('lecture-6','Лекция №6.pdf',{name:'Органическая химия',term:3},{section:'Лекции',kind:'lecture'}),
  material('practice-7','Практическая №7.pdf',{name:'Органическая химия',term:3},{section:'Практики',kind:'practice'}),
  material('generic-book','Литература. Основы химической физики.pdf',{name:'Органическая химия',term:3},{kind:'material'}),
  material('webinar','Лабораторная №7 Вебинар MTS-LINK',{name:'Органическая химия',term:3},{kind:'other'}),
  material('folder','Лабораторные работы №7 Папка',{name:'Органическая химия',term:3},{kind:'folder'})
 ];
 const result=model.recommendMaterials(context,[],[],[event],catalog,{},{
  disciplineOf:item=>item.discipline,now:'2026-12-01'
 });
 assert.equal(result.controlEvents[0].id,event.id);
 assert.ok(result.materials.some(row=>row.id==='lecture-6'));
 assert.ok(result.materials.some(row=>row.id==='practice-7'));
 assert(!result.materials.some(row=>row.id==='webinar'));
 assert(!result.materials.some(row=>row.id==='folder'));
 assert(!result.materials.some(row=>row.id==='generic-book'));
}

{
 const context={workId:'work_control',isControlContext:true,courseName:'Органическая химия',
  subject:'Органическая химия',title:'Контрольная №7',notes:'Темы 5–7',date:'2026-12-08'};
 const catalog=[
  material('control-file','Практическая №7.pdf',{name:'Органическая химия'},{kind:'practice'}),
  material('control-webinar','Практическая №7 Вебинар MTS-LINK',{name:'Органическая химия'},{kind:'other'}),
  material('control-generic','Литература по химической физике.pdf',{name:'Органическая химия'},{kind:'material'})
 ];
 const result=model.recommendMaterials(context,[],[],[],catalog,{},{
  disciplineOf:item=>item.discipline,now:'2026-12-01'
 });
 assert.deepEqual(result.materials.map(row=>row.id),['control-file']);
}

{
 const context={workId:'work_2',subject:'Органическая химия',kind:'Практическая',number:'7'};
 const item=material('rejected','Практическая №7.pdf',{name:'Органическая химия'});
 const rejected={relations:[{context:'task:work_2',materialId:'rejected',value:'reject',updated:1}]};
 assert.equal(model.recommendMaterials(context,[],[],[],[item],rejected,{
  disciplineOf:row=>row.discipline
 }).materials.length,0);
 const confirmed={relations:[{context:'task:work_2',materialId:'rejected',value:'confirm',updated:2}]};
 const result=model.recommendMaterials(context,[],[],[],[item],confirmed,{
  disciplineOf:row=>row.discipline
 });
 assert.equal(result.materials[0].confirmed,true);
 assert.equal(result.materials[0].confidence,'high');
}

{
 const context={subject:'Органическая химия'};
 const completed={id:'mtk_done',courseName:'Органическая химия',title:'Тест',date:'2026-12-10',status:'completed'};
 assert.equal(model.relatedControls(context,[completed],'2026-12-01').length,0);
}

console.log('smart preparation model: ok');
