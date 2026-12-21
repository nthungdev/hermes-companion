// Simulation only. These are presentation states, not gateway method names.
const scenarios={
 pending:   ['Review request','Approval needed','pending','Review the change to 3:30 PM'],
 offline:   ['Disconnected','Connection lost','held','Reconnect to check whether this request is still open.'],
 checking:  ['Checking','Checking request','held','Checking for changes since the connection dropped…'],
 withdrawn: ['Cancelled','Request cancelled','review','The gateway withdrew the request. No decision is needed.'],
 running:   ['Waiting','Allowed once','running','Approved. Waiting for the calendar result…'],
 declined:  ['Declined','Declined','review','Declined. The review stays at 2 PM.'],
 unknown:   ['Missing result','Result unknown','held','No result arrived after approval. Check the original request before taking another action.'],
 failed:    ['Tool error','Update failed','review','Calendar access was denied. The review stays at 2 PM.'],
 success:   ['Completed','Calendar updated','review','Calendar updated. Maya and Eli were notified.'],
 http:      ['HTTP only','Approvals unavailable','held','This connection supports text chat only. Connect over WebSocket to check the request.']
}
const demoFeatures={
 projects:'Project filter',scope:'Start chats in projects',rename:'Rename chats',archive:'Archive chats',routines:'Scheduled routines',images:'Image attachments',
 documents:'Document attachments',skills:'Installed skills',connections:'Connection status'
}
function setupScenarios(){
 const enabled=new Set(Object.keys(demoFeatures))
 const offline=()=>['offline','checking'].includes(decision)
 const supports=key=>!core.checked && !offline() && decision!=='http' && enabled.has(key)
 let timer
 function refresh(){
   if(offline() || decision==='http')$('.notice').hidden=true
   $('.project-filter').hidden=!supports('projects')
   $('.routines').hidden=!supports('routines')
   $('.identity div span').textContent=connection()
   root.classList.toggle('disconnected',offline())
   $('.network').hidden=!offline()
   $('.network').textContent=decision==='checking'?'Reconnecting…':'Offline · Drafts stay on this screen'
   threads.forEach(thread=>thread.checkStage())
   renderTasks()
 }
 function connection(){
   if(offline())return 'Home gateway · Offline'
   return decision==='http'?'Home gateway · HTTP':'Home gateway'
 }
 function transition(next){
   clearTimeout(timer)
   decision=next
   const [,label,state,note]=scenarios[next]
   const task=tasks.find(t=>t.id===0)
   Object.assign(task,{state,note})
   data[0].note=label
   const pending=next==='pending'
   $('.lead').textContent=next==='success'?'Your design review now starts at 3:30 PM.':
     next==='unknown'?'The original review was at 2 PM. The new time is unconfirmed.':
     next==='running'?'You allowed the move to 3:30 PM. The calendar has not confirmed it yet.':
     'Your 2 PM design review overlaps with your dentist appointment. Everyone is free at 3:30.'
   $('.change').open=false
   $('.args').open=false
   $('.actions').hidden=!pending
   $('.brief-link').hidden=!pending
   $('.change strong').textContent=pending?'Move design review?':'Original request'
   $('.change .time').innerHTML=pending || next==='success'
     ? `<s>2:00 PM</s> ${icon('arrow')} 3:30 PM`
     : 'Proposed time · 3:30 PM'
   $('.change small').innerHTML=label+' '+icon('down')
   $('.change .info').firstChild.textContent='Monday, June 8 · 30 min · New York'
   $('.change .info').querySelector('br').nextSibling.textContent=pending?'Maya and Eli will receive an update.':'Proposed recipients · Maya and Eli'
   $('.result').textContent=pending?'':note
   $('.result').dataset.state=next
   $('.recheck').hidden=!['offline','unknown','http'].includes(next)
   if(offline())threads.forEach(thread=>thread.stopStream())
   $('.recheck').textContent=next==='unknown'?'Check for result':next==='http'?'Try WebSocket':'Reconnect'
   refresh()
   if(['success','failed','pending'].includes(next))notifyChat(0,label)
 }
 function waitForReplay(){
   const outcome=decision==='unknown'?'success':'pending'
   transition('checking')
   if(outcome==='success')$('.lead').textContent='Checking the calendar result. The new meeting time is still unconfirmed.'
   // Each sample below has a matching result or an open request in its replay.
   timer=setTimeout(()=>transition(outcome),1100)
 }
 function decide(approved){
   if(decision!=='pending')return
   transition(approved?'running':'declined')
   if(approved)timer=setTimeout(()=>transition('success'),2400)
 }
 function choose(name){
   select(0)
   transition(name)
   $('.brief .scroll').scrollTop=0
   if(name==='pending')reviewChange()
 }
 function controls(){
   const choices=['pending','offline','withdrawn','unknown','failed','http']
   showSheet('Simulate gateway',choices.map(key=>[scenarios[key][0],()=>choose(key)]))
   const extra=document.createElement('button')
   extra.textContent='Optional features'
   extra.onclick=()=>{
     showSheet('Optional features',[['These switches only affect this preview.']])
     for(const [key,title] of Object.entries(demoFeatures)){
       const label=document.createElement('label')
       label.innerHTML=title+'<input type="checkbox">'
       const checkbox=label.querySelector('input')
       checkbox.checked=enabled.has(key)
       checkbox.onchange=()=>{
         if(checkbox.checked)enabled.add(key)
         else enabled.delete(key)
         refresh()
       }
       dialog.append(label)
     }
   }
   dialog.append(extra)
 }
 $('#simulate').onclick=controls
 core.onchange=refresh
 return {supports,offline,connection,decide,choose,waitForReplay,refresh}
}
