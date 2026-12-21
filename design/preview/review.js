const bot = `<svg class="bot" aria-hidden="true" viewBox="0 0 32 26" fill="currentColor" stroke="none">
 <path d="M14 0h4v3h-1v3h7v3h3v3h4v7h-4v3h-4v4h-4v-4h-6v4H9v-4H5v-3H1v-7h4V9h3V6h7V3h-1Z"/>
 <path fill="white" d="M9 11h4v6H9zm10 0h4v6h-4z"/></svg>`
const combined = document.documentElement.classList.contains('combined')
const options = combined ? {a:'Almanac'} : {a:'Almanac',b:'Echo',c:'Relay'}
const main = document.querySelector('main')
const small = matchMedia('(max-width: 759px)')
function layout(view){
  if(combined)view='a'
  main.dataset.view = view
  for(const b of document.querySelectorAll('nav button')) b.setAttribute('aria-pressed',b.dataset.view===view)
  for(const phone of main.children) phone.hidden=view!=='all' && phone.id!==view
}
document.querySelector('nav').onclick=e=>{
  const view=e.target.closest('button')?.dataset.view
  if(view) layout(view)
}
function render(id){
 const a=id==='a', b=id==='b', c=id==='c'
 const section=document.createElement('section')
 section.id=id
 section.setAttribute('aria-label',options[id])
 section.innerHTML=`
 <div class="label"><b>${id.toUpperCase()}</b> ${options[id]} <span>${a?'Daily brief':b?'Voice session':'Agent activity'}</span></div>
 <article>
 <div class="bar">${button('menu','Open sessions')}
 <strong>${a?'Hermes':b?'Hermes Voice':bot+' Hermes'} </strong>
 ${button('more','Session options')}</div>
 <div class="scroll">
 ${a?`<div class="intro"><small>Monday, June 8</small><h1>Good morning, <i>Hung.</i></h1></div>
 <canvas width="760" height="340"></canvas>
 <h2>Your morning brief</h2>
 <p>You have three meetings today. Your 2 PM design review overlaps with your dentist appointment.</p>`:
 b?`<canvas width="760" height="492"></canvas>
 <div class="state">Waiting for approval</div>
 <p>You have a conflict at 2 PM. You, Maya and Eli are all free at 3:30.</p>`:
 `<div class="topic"><small>Today &nbsp; / &nbsp; 9:41 AM</small><h1>Design review</h1></div>
 <div class="prompt">Find a better time for my 2 PM design review.</div>
 <div class="agent">${bot} Hermes <span>9:41 AM</span></div>
 <details class="steps"><summary>${icon('check')} Checked 3 calendars ${icon('down')}</summary>Hung, Maya and Eli are free after 3 PM.</details>
 <p>Your dentist appointment ends at 2:45. Everyone can make 3:30.</p>`}
 <div class="card">
 <details class="change"><summary>
 <small>${icon('calendar')}${a?'Proposed change':b?'Calendar':'Approval required'} ${icon('down')}</small>
 <strong>${a?'Move design review?':b?'Move design review?':'Move design review'}</strong>
 <div class="time"><s>2:00 PM</s> ${icon('arrow')} 3:30 PM</div>
 ${c?'<div class="guests"><b>H</b><b>M</b><b>E</b> You, Maya and Eli</div>':''}
 </summary>
 <div class="info">Mon, June 8 · 30 minutes · New York<br>Calendar will notify Maya and Eli.<br><code>calendar.update_event</code></div>
 </details>
 <div class="actions"><button class="decline">Decline</button><button class="approve">Allow once</button></div>
 </div>
 <div class="messages" aria-live="polite"></div>
 </div>
 <form>${button('plus','Quick prompts')}<input aria-label="Message Hermes" placeholder="${b?'Type instead…':'Ask Hermes…'}" autocomplete="off">${button('voice','Try simulated voice')}</form>
 <div class="sheet" hidden></div>
 </article>`
 main.append(section)
 const $=s=>section.querySelector(s)
 if(!c) drawArt($('canvas'),id)
 const sheet=$('.sheet'), field=$('input'), log=$('.messages')
 let choice=''
 function scroll(){ $('.scroll').scrollTop=$('.scroll').scrollHeight }
 function say(content,user=false){
   const line=document.createElement('div')
   line.className=user?'prompt':'answer'
   line.textContent=content
   log.append(line)
   scroll()
 }
 function close(){sheet.hidden=true; $('.bar').inert=$('.scroll').inert=$('form').inert=false}
 function show(title,items){
   sheet.innerHTML=`<h2>${title}</h2>${button('close','Close')}`
   for(const [label,action] of items){
     const btn=document.createElement('button')
     btn.textContent=label
     btn.onclick=()=>{close(); action()}
     sheet.append(btn)
   }
   $('.bar').inert=$('.scroll').inert=$('form').inert=true
   sheet.hidden=false
   $('.close').onclick=close
   $('.close').focus()
 }
 section.onkeydown=e=>{if(e.key==='Escape'){if(sheet.hidden && study)study.endVoice();else close()}}
 const study = combined && setupStudy(section, scroll)
 function decide(approved){
   if(choice)return
   choice=approved?'Moved to 3:30 PM. Maya and Eli were notified.':'Kept the review at 2 PM. No updates sent.'
   $('.actions').remove()
   $('.change').open=false
   $('.change small').textContent=approved?'Approved once':'Declined'
   $('.change strong').textContent='Design review'
   $('.time').textContent=approved?'3:30 PM':'2:00 PM'
   if(!study) $('.info').innerHTML='Mon, June 8 · 30 minutes · New York<br><code>calendar.update_event</code>'
   if(b) $('.state').textContent=approved?'Calendar updated':'Change declined'
   if(study) study.complete(approved,choice)
   if(!study)say(choice)
   else scroll()
 }
 $('.approve').onclick=()=>decide(true)
 $('.decline').onclick=()=>decide(false)
 $('.change').ontoggle=()=>{if($('.change').open)scroll()}
 $('.menu').onclick=()=>show('Sessions',[
   ['Design review · Today',scroll],
   ['Weekly recap · Friday',()=>show('Weekly recap',[['You closed 4 tasks last week. Return to today.',scroll]])]
 ])
 $('.more').onclick=()=>show('Session options',[
   ['Review calendar request',()=>{$('.change').open=true;scroll()}],
   ['Restart demo',()=>restart(id)]
 ])
 function ask(text){
   say(text,true)
   if(/who|attend/i.test(text))say('You, Maya Chen and Eli Park.')
   else if(/tomorrow/i.test(text))say('Tomorrow is open until 11 AM.')
   else if(/time|schedule|when|today/i.test(text))say(choice||'The review is still at 2 PM. I need your approval to move it.')
   else say('This demo covers your design review. Try “Who is attending?” or “What time is it scheduled?”')
 }
 const prompts=['Who is attending?','What time is it scheduled?','What about tomorrow?']
 const shortcuts=()=>prompts.map(t=>[t,()=>ask(t)])
 $('.plus').type='button'
 $('.plus').onclick=()=>show('Quick prompts',shortcuts())
 const voice=$('.voice')
 field.oninput=()=>{
   const send=!!field.value.trim()
   voice.innerHTML=icon(send?'send':'voice')
   voice.title=send?'Send':'Try simulated voice'
   voice.setAttribute('aria-label',voice.title)
 }
 $('form').onsubmit=e=>{
   e.preventDefault()
   if(!field.value.trim() && study)study.toggleVoice()
   else if(!field.value.trim())show('Simulate a voice reply',choice?shortcuts():[
     ['“Allow once”',()=>decide(true)],['“Decline”',()=>decide(false)],...shortcuts()])
   else {ask(field.value.trim()); field.value='';field.oninput()}
 }
 return section
}
function restart(id){
 const old=document.getElementById(id)
 const next=render(id)
 old.replaceWith(next)
 layout(main.dataset.view)
}
function reset(){
 main.replaceChildren()
 Object.keys(options).forEach(render)
 layout(main.dataset.view|| (small.matches?'a':'all'))
}
document.querySelector('#reset').onclick=reset
small.onchange=()=>layout(small.matches?'a':'all')
reset()
