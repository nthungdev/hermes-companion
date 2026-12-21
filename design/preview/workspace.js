// Sample sessions never connect to a gateway or request device permissions.
const samples = [
  { title:'Morning brief', project:'personal', time:'9:41 AM', note:'Approval needed' },
  { title:'Gateway reconnect', project:'companion', time:'9:16 AM', note:'2 checks passed',
    question:'Why did the watch lose my reply when Wi-Fi dropped?',
    steps:['Read reconnect.log · Last event 48','Checked replay · Resumed at 52'],
    heading:'A gap in the replay',
    text:'The watch reconnected after event 48. It resumed at 52, so the last three pieces of the reply never appeared.',
    file:'reconnect.log', body:'09:15:02   received   48\n09:15:03   offline\n09:15:11   resumed    52',
    conclusion:'Resume after the last event the watch actually displayed. Ignore duplicate events when the phone reconnects.',
    prompts:['How do I test this?', 'Which events were missed?'],
    replies:['Disconnect after event 48, then reconnect. Check that events 49 through 52 appear once each.','Events 49, 50 and 51 were missing.'] },
  { title:'Lakeside walk', project:'personal', time:'8:05 AM', note:'Started on watch',
    question:'Find a short walk before lunch.', steps:['Checked the trail map'],
    heading:'Take the east trail', text:'The lake loop takes 35 minutes. Leave at 11:15 and you should be back by 11:50.',
    file:'Walk notes',body:'2.4 km · 35 min\nEast gate › Pine footbridge › East gate',
    conclusion:'The west path is closed for repairs today.',
    prompts:['Where do I start?', 'When should I leave?'],replies:['Use the east gate and follow the lake toward Pine footbridge.','Leave at 11:15 AM for a ten-minute buffer before lunch.'] },
  { title:'Weekly recap', project:'companion', time:'Friday', note:'Recap available',
    question:'Summarize this week’s companion work.', steps:['Reviewed 4 changes','Collected open items'],
    heading:'Three fixes shipped', text:'The watch now explains rejected syncs. The phone keeps chat online after cancellation and makes status icons easier to read.',
    file:'Review checklist', body:'01   Reconnect on Wi-Fi\n02   Verify watch handoff\n03   Check approval expiry',
    conclusion:'One item remains open. Test a pending approval while switching screens.',
    prompts:['What is still open?', 'What should I test?'],replies:['Fold the phone while an approval is open. Check that only one response is possible.','Check that the watch and phone show the same decision.'] }
]
const glyphs={
  search:'M17 17l5 5M19 11a8 8 0 1 1-16 0 8 8 0 1 1 16 0',
  file:'M5 2h9l5 5v15H5zM14 2v6h5M9 12h6M9 16h5',
  watch:'M7 7h10v10H7zM9 7V3h6v4M9 17v4h6v-4',
  chat:'M3 4h18v13H9l-6 4zM8 9h8M8 13h5',
  clock:'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 7v5l3 2',
  gear:'M3 7h7m4 0h7M3 17h11m4 0h3M10 4v6h4V4zM14 14v6h4v-6z'
}
Object.assign(paths,glyphs)
const avatar = '<span class="portrait"><img src="hermes-avatar.png" alt=""></span>'
const workspace=document.querySelector('main')
const control=(name,label)=>button(name,label).replace('<button','<button type="button"')

paths.tasks='M3 6l2 2 4-5m3 3h9M3 16l2 2 4-5m3 3h9'
paths.mic='M9 5a3 3 0 0 1 6 0v7a3 3 0 0 1-6 0zM5 11a7 7 0 0 0 14 0M12 18v4'
const root=document.querySelector('#a')
const $=selector=>document.querySelector(selector)
const prefsButton=`<button class="prefs" aria-label="Settings">${avatar}</button>`
const core=$('#core')
const params=new URLSearchParams(location.search)
if(params.has('embed'))document.body.classList.add('embedded')
const data=samples.map(row=>({...row}))
const threads=[]
let current=0
let decision='pending'
const stateNames={pending:'Needs input',running:'Working',review:'Ready for review',held:'On hold'}
const tasks=[
 {id:0,title:'Move design review',state:'pending',note:'Review the change to 3:30 PM'},
 {id:3,title:'Weekly recap',state:'review',note:'Review checklist · 3 items'},
 {id:1,title:'Gateway reconnect',state:'held',note:'Previous reply interrupted'}
]
root.innerHTML=`
 <aside>
  <div class="identity">${prefsButton}<div><b>Hermes</b><span>Home gateway</span></div>${control('close','Back to chat')}</div>
  <div class="pages">
   <label class="lookup">${icon('search')}<input type="search" aria-label="Search chats" placeholder="Search chats"></label>
   <label class="project-filter optional">Project<select><option value="">All projects</option></select></label>
   <small class="filterHint" hidden>History only. New chats use the gateway default.</small>
   <div class="list"></div>
   <button class="archiveView" hidden></button>
  </div>
  <button class="compose">${icon('plus')} <span>New chat</span></button>
 </aside>
 <div class="desk"><div class="network" role="status" hidden></div>
  <div class="notice" hidden><button class="openNotice" aria-live="polite"></button>${control('close','Dismiss notification')}</div>
  <article class="tasks" hidden>
    <div class="bar">${control('menu','Open chats')}<strong tabindex="-1">Tasks</strong>${prefsButton}</div>
    <div class="scroll">
      <small>Home gateway</small>
      <h1>Task activity</h1>
      <div class="tasklist"></div>
      <div class="optional routines"><h2>Routines</h2>
       <div id="jobs"></div>
      </div>
    </div>
  </article>
  <nav class="destinations" aria-label="Workspace">
   <button id="chat">${icon('chat')} Chat</button>
   <button id="tasks">${icon('tasks')} Tasks <b></b></button>
  </nav>
 </div>
 <dialog></dialog>`
const desk=$('.desk'), dialog=$('dialog'), project=$('.project-filter select'), search=$('.lookup input')
for(const group of projects)project.add(new Option(group.name,group.id))
$('.notice .close').onclick=()=>$('.notice').hidden=true
$('.archiveView').onclick=()=>{archivedOnly=!archivedOnly;renderList()}
const briefBody=`
 <div class="intro"><small>Monday, June 8</small><h1>Good morning, <i>Hung.</i></h1></div>
 <canvas width="760" height="340" aria-hidden="true"></canvas>
 <h2>Your morning brief</h2>
 <p class="lead">Your 2 PM design review overlaps with your dentist appointment. Everyone is free at 3:30.</p>
 <button class="brief-link">${icon('calendar')} Review proposed change ${icon('arrow')}</button>
 <details class="change">
   <summary><small>Approval needed ${icon('down')}</small><strong>Move design review?</strong>
    <div class="time"><s>2:00 PM</s> ${icon('arrow')} 3:30 PM</div></summary>
   <div class="info">Monday, June 8 · 30 min · New York<br>Maya and Eli will receive an update.
   <details class="args"><summary>Request details ${icon('down')}</summary>
    <pre></pre></details></div>
   <div class="actions"><button class="decline">Decline</button><button class="approve">Allow once</button></div>
 </details>
 <div class="result" role="status"></div><button class="recheck" hidden></button>`
const request={session_id:'brief',request_id:'demo-1',tool_name:'calendar_update',description:'Move design review to 3:30 PM and notify Maya and Eli',choices:['once','deny']}
function showSheet(title,items){
 dialog.replaceChildren()
 const heading=document.createElement('h2')
 heading.textContent=title
 dialog.append(heading)
 dialog.insertAdjacentHTML('beforeend',control('close','Close'))
 dialog.querySelector('.close').onclick=()=>dialog.close()
 for(const [label,action] of items){
   const row=document.createElement(action?'button':'p')
   row.textContent=label
   if(action)row.onclick=()=>{dialog.close();action()}
   dialog.append(row)
 }
 if(!dialog.open)dialog.showModal()
}
const coverOptions={sunrise:'Sunrise',night:'Moonlight',none:'No artwork'}
let cover=Object.hasOwn(coverOptions,params.get('cover'))?params.get('cover'):'sunrise'
function paintBrief(canvas){
 canvas.hidden=cover==='none'
 if(canvas.hidden)return
 canvas.width=760
 if(cover==='sunrise')drawSunrise(canvas)
 else drawArt(canvas,'a')
}
function coverPicker(){
 const row=document.createElement('label')
 row.textContent='Brief artwork'
 const select=document.createElement('select')
 for(const [value,title] of Object.entries(coverOptions))select.add(new Option(title,value))
 select.value=cover
 select.onchange=()=>{
   cover=select.value
   paintBrief($('.brief canvas'))
 }
 row.append(select)
 return row
}
function settings(){
 showSheet('Settings',[[gateway.connection()+' · Simulation'],['Manage gateways',()=>location.href=appearance.link('setup.html?view=gateways')],['Wear OS preview',()=>location.href=appearance.link('setup.html?view=wrist')],['Open watch conversation',()=>select(2)]])
 dialog.append(coverPicker())
 const alertsRow=document.createElement('label')
 alertsRow.innerHTML='In-app alerts<input type="checkbox">'
 const toggle=alertsRow.querySelector('input')
 toggle.checked=alerts
 toggle.onchange=()=>{alerts=toggle.checked;if(!alerts)$('.notice').hidden=true}
 dialog.append(alertsRow)
 for(const [name,label] of [['large','Large replies'],['quiet','Reduce motion']]){
   const row=document.createElement('label')
   row.innerHTML=`${label}<input type="checkbox">`
   const input=row.querySelector('input')
   input.checked=root.classList.contains(name)
   input.onchange=()=>root.classList.toggle(name,input.checked)
   dialog.append(row)
 }
}
function renderList(){
 if(!data.some(item=>item.archived))archivedOnly=false
 syncPicker()
 const list=$('.list')
 list.replaceChildren()
 for(const [i,item] of data.entries()){
   if(!!item.archived!==archivedOnly)continue
   if(gateway.supports('projects') && project.value && item.project!==project.value)continue
   if(![item.title,item.question,item.text,item.body,threads[i]?.querySelector('.messages').textContent].join(' ').toLowerCase().includes(search.value.trim().toLowerCase()))continue
   const row=document.createElement('button')
   row.dataset.open=i
   row.setAttribute('aria-current',String(i===current))
   row.innerHTML=`${icon(['spark','chat','watch','clock'][i]||'chat')}<span><b></b><em></em></span><time></time>`
   row.querySelector('b').textContent=item.title
   row.querySelector('em').textContent=item.note
   row.querySelector('time').textContent=item.time
   row.onclick=()=>select(i)
   list.append(row)
 }
 if(!list.children.length)list.textContent='No matching chats.'
}
function renderTasks(){
 const count=tasks.filter(t=>t.state==='pending').length
 $('#tasks b').textContent=count||''
 const list=$('.tasklist')
 list.replaceChildren()
 for(const [state,name] of Object.entries(stateNames)){
   const group=tasks.filter(t=>t.state===state)
   if(!group.length)continue
   list.insertAdjacentHTML('beforeend',`<small class="${state}">${name} · ${group.length}</small>`)
   for(const task of group){
     const row=document.createElement('button')
     row.innerHTML=`<span><b></b><em></em></span>${icon('arrow')}`
     row.querySelector('b').textContent=task.title
     row.querySelector('em').textContent=task.note
     row.onclick=()=>{
       select(task.id)
       if(task.id===0)reviewChange()
       else threads[task.id].querySelector('.messages').scrollIntoView({block:'nearest'})
     }
     list.append(row)
   }
 }
 if(!list.children.length)list.textContent='No active tasks.'
 renderList()
}
function destination(isTasks){
 root.classList.remove('browsing')
 $('.tasks').hidden=!isTasks
 threads.forEach((thread,i)=>thread.hidden=isTasks||i!==current)
 $('#tasks').setAttribute('aria-pressed',isTasks)
 $('#chat').setAttribute('aria-pressed',!isTasks)
 placeNavigation()
 if(!params.has('embed'))desk.querySelector('article:not([hidden]) strong').focus({preventScroll:true})
}
function select(i){
 if($('.notice').dataset.chat===String(i))$('.notice').hidden=true
 current=i
 if(!threads[i])threads[i]=makeThread(i)
 threads[i].checkStage()
 renderList()
 destination(false)
}
function reviewChange(){
 const change=$('.change')
 change.open=true
 if(!params.has('embed'))change.querySelector('summary').focus({preventScroll:true})
 change.scrollIntoView({block:'nearest'})
}
function addRoutine(title,schedule,brief=false){
 const details=document.createElement('details')
 details.innerHTML=`<summary>${icon('clock')}${title} ${icon('down')}</summary><p></p><div class="routine-options"></div>`
 const controls=details.querySelector('div')
 const add=(label,fn)=>{
   const btn=document.createElement('button')
   btn.textContent=label
   btn.onclick=fn
   controls.append(btn)
   return btn
 }
 let paused=false
 const status=details.querySelector('p')
 status.textContent=schedule
 const pause=add('Pause',()=>{
   paused=!paused
   pause.textContent=paused?'Resume':'Pause'
   status.textContent=paused?'Paused · No upcoming runs':schedule
 })
 if(brief)add('Artwork',()=>{
   showSheet('Brief artwork',[['Display preference for this device. Changing the cover leaves the schedule untouched.']])
   dialog.append(coverPicker())
 const alertsRow=document.createElement('label')
 alertsRow.innerHTML='In-app alerts<input type="checkbox">'
 const toggle=alertsRow.querySelector('input')
 toggle.checked=alerts
 toggle.onchange=()=>{alerts=toggle.checked;if(!alerts)$('.notice').hidden=true}
 dialog.append(alertsRow)
 })
 add('Remove',()=>showSheet('Remove '+title+'?',[
   ['This only removes the sample schedule. Previous chats and open requests stay available.'],
   ['Cancel',()=>{}],['Remove routine',()=>{
     details.remove()
     if(!$('#jobs').children.length)$('#jobs').textContent='No scheduled routines.'
   }]
 ]))
 $('#jobs').append(details)
}
addRoutine('Morning brief','Daily at 8 AM · Next run tomorrow at 8 AM',true)
addRoutine('Weekly recap','Fridays at 5 PM · Next run June 12 at 5 PM')
const gateway=setupScenarios()
function makeThread(i){
 const item=data[i]
 const thread=document.createElement('article')
 thread.className=i===0?'brief':'conversation'
 thread.innerHTML=`
  <div class="bar">${control('menu','Open chats')}<strong tabindex="-1"></strong>${prefsButton}</div>
  <button class="sessionInfo"><span></span>${icon('down')}</button>
  <div class="scroll">
   ${i===0?briefBody:`
    ${item.question?`<div class="prompt">${item.question}</div>
     <details class="trace"><summary>${icon('check')} ${item.note} ${icon('down')}</summary><ol>${item.steps.map(step=>`<li>${step}</li>`).join('')}</ol></details>
     <h2>${item.heading}</h2><p>${item.text}</p>
     <details class="artifact" open><summary>${icon('file')}${item.file} ${icon('down')}</summary><pre>${item.body}</pre></details>
     <p>${item.conclusion}</p>${i===1?'<small>Reply interrupted</small>':''}`:
     `<div class="empty">${avatar}<h2>What's on your mind?</h2><p>Try a sample question below.</p></div>`}`}
   <div class="messages" aria-live="polite"></div>
   <div class="suggestions"></div>
  </div>
  <div class="staged" hidden><button type="button"></button></div>
  <form>${control('plus','Add to chat')}<input aria-label="Message Hermes" placeholder="Ask Hermes…">${control('mic','Simulate dictation')}
    <button class="submit" aria-label="Send">${icon('send')}</button></form>`
 desk.append(thread)
 const get=s=>thread.querySelector(s)
 const input=get('input'), submit=get('.submit'), staged=get('.staged')
 get('.sessionInfo').onclick=()=>chatDetails(i)
 if(i!==0){
   const title=document.createElement('h2')
   title.className='compact-title'
   title.textContent=item.title
   get('.scroll').prepend(title)
 }
 if(i===0){
   paintBrief(get('canvas'))
   get('.args pre').textContent=JSON.stringify(request,null,2)
   get('.brief-link').onclick=reviewChange
   get('.recheck').onclick=gateway.waitForReplay
   get('.approve').onclick=()=>gateway.decide(true)
   get('.decline').onclick=()=>gateway.decide(false)
   get('.args').ontoggle=()=>{if(get('.args').open)get('.actions')?.scrollIntoView({block:'nearest'})}
 }
 const prompts=item.project==='companion' && !item.question?['Summarize recent fixes','What should I test?']:i===0?['Who is attending?', 'What time is the review?']:item.prompts||['What is on my calendar?', 'Summarize recent fixes']
 const replies=item.replies||(item.project==='companion'?[samples[3].text,samples[3].conclusion]:['You have three meetings today. See Morning brief for the review time.',samples[3].text])
 let timer=null, interrupt, attachment='', dictated=''
 function stage(name){
   attachment=name
   input.placeholder='Ask Hermes…'
   staged.hidden=!name
   staged.querySelector('button').textContent=name+'  ×'
   staged.querySelector('button').setAttribute('aria-label','Remove '+name)
 }
 staged.querySelector('button').onclick=()=>stage('')
 function insert(text,voice=false){
   input.value=[input.value,text].filter(Boolean).join(' ')
   dictated=voice?input.value:''
   input.focus()
 }
 get('.plus').onclick=()=>{
   const options=[['Quick prompts',()=>showSheet('Quick prompts',prompts.map(p=>[p,()=>insert(p)]))]]
   const available=[
     ['images','Attach sample image',()=>stage('trail.png')],
     ['documents','Attach sample document',()=>stage('agenda.txt')],
     ['skills','Skills',()=>showSheet('Installed skills',[['Select a skill to mention in your draft.'],...['summarize','meeting-notes'].map(name=>[name,()=>insert('Use the '+name+' skill.')])])],
     ['connections','Connections',()=>showSheet('Connections',[['Sample accounts for Home gateway'],['Calendar · Connected'],['Drive · Not connected']])]]
   for(const [key,label,open] of available)if(gateway.supports(key))options.push([label,open])
   showSheet('Add to chat',options)
 }
 get('.mic').onclick=()=>showSheet('Simulated dictation',[
   ['Choose a transcript to edit before sending. No microphone access.'],
   ...prompts.map(p=>[p,()=>insert(p,true)])])
 function send(text,voice=false,file=''){
   if(!text || timer || item.archived)return
   if(item.note==='Draft' && item.project && (!gateway.supports('scope') || !gateway.supports('projects')) && !gateway.offline()){
     showSheet('Project unavailable',[['Your draft is still here. Restore project access or start a separate chat.']])
     return
   }
   if(gateway.offline()){
     showSheet('Connection lost',[['Your draft is still here. Reconnect to send it.'],['Reconnect',gateway.waitForReplay]])
     return
   }
   if(i===0 && decision==='unknown'){
     showSheet('Result unknown',[['Check the result before sending another message.'],['Check for result',gateway.waitForReplay]])
     return
   }
   if(i===0 && ['pending','running'].includes(decision)){
     showSheet('This turn is still open',decision==='pending'
       ?[['Your draft is saved in this chat. Review the request before sending another message.'],['Review change',reviewChange]]
       :[['Wait for the calendar result. Your draft is still here.']])
     return
   }
   if(i!==0 && !item.question && !get('.messages').children.length){
     item.title=text.slice(0,36)
     updateHeading(i)
     get('.empty').remove()
   }
   const log=get('.messages')
   const turn=document.createElement(voice?'details':'div')
   if(voice)turn.innerHTML=`<summary>${icon('mic')} Voice message ${icon('down')}</summary>`
   const prompt=document.createElement('div'), answer=document.createElement('div')
   prompt.className='prompt'
   prompt.textContent=(file?file+' · ':'')+text
   answer.className='answer'
   turn.append(prompt,answer)
   log.append(turn)
   if(voice)turn.open=true
   const index=prompts.indexOf(text)
   const reply=i===0 && index===1?$('.lead').textContent:
     i===0 && index===0?'You, Maya Chen and Eli Park.':
     replies[index]||'This preview uses sample replies. Choose a quick prompt to try another question.'
   const words=reply.split(' ')
   let position=0
   let task=tasks.find(t=>t.id===i)
   // Preserve the calendar decision while the brief handles a follow-up.
   if(i===0)task=null
   if(!task && i!==0){
     task={id:i,title:item.title}
     tasks.push(task)
   }
   function update(state,note){
     if(task){task.state=state;task.note=note;item.note=note}
     renderTasks()
   }
   function finish(interrupted){
     clearInterval(timer)
     timer=null
     if(interrupted)answer.append(' … [Stopped]')
     if(voice)turn.open=false
     update(interrupted?'held':'review',interrupted?'Reply stopped':'Reply ready')
     if(!interrupted)notifyChat(i,'Reply ready')
     submit.innerHTML=icon('send')
     submit.setAttribute('aria-label','Send')
     get('.suggestions').inert=false
   }
   update('running','Replying…')
   submit.innerHTML='<span class="stop"></span>'
   submit.setAttribute('aria-label','Stop reply')
   get('.suggestions').inert=true
   interrupt=()=>finish(true)
   timer=setInterval(()=>{
     answer.textContent=words.slice(0,++position).join(' ')
     get('.scroll').scrollTop=get('.scroll').scrollHeight
     if(position===words.length)finish(false)
   },110)
   return true
 }
 if(i!==0)for(const text of prompts){
   const btn=document.createElement('button')
   btn.textContent=text
   btn.onclick=()=>send(text)
   get('.suggestions').append(btn)
 }
 get('form').onsubmit=e=>{
   e.preventDefault()
   if(timer)return interrupt()
   if(!input.value.trim()){input.focus();return}
   if(!send(input.value.trim(),input.value===dictated,attachment))return
   input.value=''
   dictated=''
   stage('')
 }
 thread.stopStream=()=>{if(timer)interrupt()}
 thread.checkStage=()=>{
   if(attachment && !gateway.supports(attachment.endsWith('.png')?'images':'documents')){
     stage('')
     input.placeholder='Attachment removed · Text only'
   }
   updateHeading(i)
 }
 return thread
}
root.addEventListener('click',e=>{
 if(e.target.closest('.prefs'))settings()
 if(e.target.closest('.menu')){
   root.classList.add('browsing')
   placeNavigation()
   search.focus()
 }
})
function closeDrawer(){
 root.classList.remove('browsing')
 placeNavigation()
 if(!params.has('embed'))desk.querySelector('article:not([hidden]) strong').focus({preventScroll:true})
}
$('aside .close').onclick=closeDrawer
$('aside').onkeydown=e=>{if(e.key==='Escape')closeDrawer()}
$('.compose').onclick=()=>{
 search.value=''
 archivedOnly=false
 const scope=gateway.supports('projects') && gateway.supports('scope')?project.value:''
 if(!scope)project.value=''
 data.push({title:'New chat',time:'Now',note:'Draft',project:scope})
 select(data.length-1)
 threads[current].querySelector('input').focus()
}
project.onchange=renderList
search.oninput=renderList
$('#chat').onclick=()=>destination(false)
$('#tasks').onclick=()=>destination(true)
const compact=matchMedia('(max-width:759px)')
const destinations=$('.destinations')
function placeNavigation(){
 const layout=compact.matches||workspace.dataset.size==='cover'?'cover':
   workspace.dataset.size==='duo'?'duo':'fold'
 root.dataset.layout=layout
 const bar=desk.querySelector('article:not([hidden]) .bar')
 const info=bar?.parentElement.querySelector('.sessionInfo')
 if(info){
   if(layout==='cover')bar.after(info)
   else bar.append(info)
 }
 if(layout==='duo')root.append(destinations)
 else if(layout==='fold'||root.classList.contains('browsing'))$('.pages').before(destinations)
 else if(bar)bar.querySelector('.prefs').before(destinations)
}
compact.addEventListener('change',placeNavigation)
function sizePreview(size){
 workspace.dataset.size=size
 placeNavigation()
 for(const btn of document.querySelectorAll('[data-size]'))btn.setAttribute('aria-pressed',btn.dataset.size===size)
}
for(const btn of document.querySelectorAll('[data-size]'))btn.onclick=()=>sizePreview(btn.dataset.size)
$('#reset').onclick=()=>location.reload()
function wireframe(active){
 root.classList.toggle('wire',active)
 $('#wire').setAttribute('aria-pressed',active)
}
$('#wire').onclick=()=>wireframe(!root.classList.contains('wire'))
sizePreview(params.get('size')||'auto')
wireframe(params.has('wire'))
select(0)
renderTasks()
core.checked=params.has('core')
gateway.refresh()
if(['offline','withdrawn','failed','unknown','http'].includes(params.get('view')))gateway.choose(params.get('view'))
switch(params.get('view')){
 case 'tasks':destination(true);break
 case 'project':project.value='companion';$('.compose').click();break
 case 'details':select(1);chatDetails(1);break
 case 'activity':select(1);$('.conversation .trace').open=true;break
 case 'alert':select(2);notifyChat(0,'Approval needed');break
 case 'history':root.classList.add('browsing');placeNavigation();break
 case 'approval':reviewChange();break
 case 'settings':settings();break
 case 'watch':select(2);break
 case 'new':$('.compose').click();break
 case 'voice':select(2);threads[2].querySelector('.mic').click();break
 case 'add':select(2);threads[2].querySelector('.plus').click();break
}
