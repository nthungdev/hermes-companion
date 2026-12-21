const query=new URLSearchParams(location.search)
const article=document.querySelector('article')
const profiles=[
 {name:'Home',address:'https://home.example.com',auth:'Browser sign-in'},
 {name:'Studio',address:'https://studio.example.com',auth:'Gateway token'}
]
let watchRequest='watchReview'
let active=0, selected=0, previous='welcome'
const action=(id,label,cls='primary')=>`<button class="${cls}" data-go="${id}">${label}</button>`
const row=(id,label,detail)=>action(id,`<div><b>${label}</b><span>${detail}</span></div>${icon('arrow')}`,'row')
const back=(id,label)=>action(id,icon('arrow')+label,'back')
const head=(tag,title,description='')=>`<small>${tag}</small><h1>${title}</h1><p>${description}</p>`
const box=(label,detail)=>`<div class="box"><small>${label}</small>${detail}</div>`
const actions=(...buttons)=>`<div class="actions">${buttons.join('')}</div>`
const avatar='<img class="avatar" src="hermes-avatar.png" alt="">'
const secondary=(id,text)=>action(id,text,'secondary')
const watch=(title,content)=>`<div class="dial"><div class="face"><small>${title}</small>${content}</div></div>`
function watchAction(){
 return secondary(watchRequest,watchRequest==='watchReview'?'Review request':'View decision')
}
const screen={
 welcome:()=>`<div class="center">${avatar}<h1>Welcome to Hermes</h1><p>Connect your own gateway to chat on your phone and watch.</p></div><canvas width="760" height="340"></canvas>${actions(action('connect','Connect a gateway'),secondary('workspace','Explore sample chats'))}`,
 connect:()=>back(previous,'Back')+head('Setup · 1 of 2','Choose a gateway','This preview uses sample addresses. Choose how to connect.')+
   row('signin','Home · HTTPS','home.example.com · Browser sign-in')+
   row('scan','Scan a QR code','Preview a Studio configuration')+
   row('unreachable','Try an unavailable host','See connection recovery'),
 scan:()=>back('connect','Setup')+head('Simulated QR scan','Review the gateway','Check the host before saving the configuration.')+
   box('Studio','https://studio.example.com<p>Gateway token · Hidden</p>')+
   actions(action('useStudio','Save sample profile'),secondary('connect','Cancel')),
 signin:()=>back('connect','Setup')+head('Setup · 2 of 2','Sign in with Hermes','Your browser would open the gateway and return you to Companion.')+
   box('Confirm the host',profiles[0].address)+actions(action('useHome','Simulate successful sign-in'),secondary('expired','Simulate expired session')),
 unreachable:()=>back('connect','Setup')+head('Unable to connect','Gateway unavailable','Check the address and network. Your saved profiles are unchanged.')+actions(action('connect','Choose another gateway')),
 expired:()=>back('gateways','Gateways')+head('Home · Session ended','Sign in again','Your chats stay on this device. Sign in again before sending a message or approving a request.')+actions(action('signin','Return to sign-in')),
 connected:()=>head('Connected',profiles[active].name+' gateway','The sample gateway is ready for chat.')+
   box('WebSocket','Connected · Approvals available')+actions(action('workspace','Open sample workspace'),secondary('pair','Set up a watch'),secondary('gateways','Manage gateways')),
 gateways:()=>head('Settings','Gateways','Choose a saved connection to inspect or switch profiles.')+
   profiles.map((p,i)=>row('profile'+i,p.name+(active===i?' · Active':''),p.address)).join('')+
   actions(action('connect','Add a gateway'),secondary('pair','Watch setup')),
 profile:()=>back('gateways','Gateways')+head('Profile',profiles[selected].name,profiles[selected].address)+
   box('Authentication',profiles[selected].auth)+row('tested','Test connection','Check gateway and approval availability')+
   (selected===0?row('expired','Sign in again','Preview an expired session'):'')+
   actions(selected===active?action('pair','Set up watch'):action('activate','Use this gateway')),
 tested:()=>back('profile','Profile')+head('Simulated test',profiles[selected].name+' is reachable','Hermes 1.0.3 · WebSocket connected')+
   box('Approvals','Available for this connection')+box('Optional features','Check each operation separately.')+actions(action('profile','Done')),
 pair:()=>back('gateways','Gateways')+head('Wear OS','Connect your watch','Use a watch already paired with this phone.')+
   box('Pixel Watch','Nearby · '+profiles[active].name+' profile')+
   (active===0?'<p>Watch sync requires a token profile. The watch cannot accept the phone’s browser sign-in.</p>':'<p>Review the profile before sending the configuration.</p>')+
   actions(active===0?action('chooseStudio','Review Studio profile'):action('sync','Review sync'),secondary('missing','Preview a missing watch')),
 missing:()=>back('pair','Watch setup')+head('Wear OS','No watch connected','Check that the watch is paired, nearby and running Companion.')+actions(action('pair','Refresh devices')),
 sync:()=>back('pair','Watch setup')+head('Studio','Sync to Pixel Watch?','The paired watch would receive the Studio gateway address and token. This preview sends nothing.')+
   box('Destination','Pixel Watch · Nearby')+actions(action('synced','Simulate sync'),secondary('pair','Cancel')),
 synced:()=>head('Wear OS','Watch configured','The sample watch confirmed the Studio configuration.')+actions(action('wrist','Open watch preview'),secondary('gateways','Gateways')),
 wrist:()=>watch('Hermes',avatar+'<h1>How can I help?</h1>'+action('listening','Speak')+secondary('prompts','Quick prompts')+watchAction()),
 listening:()=>watch('Listening · Demo',icon('voice').replace('<svg','<svg class="wave"')+'<h1>Find a short walk<br>before lunch.</h1>'+action('reply','Finish')+secondary('wrist','Cancel')),
 prompts:()=>watch('Quick prompts','<h1>Ask Hermes</h1>'+action('reply','Find a short walk')+watchAction()+secondary('wrist','Back')),
 reply:()=>watch('Hermes','<h1>East trail</h1><p>Leave at 11:15 AM for a 35 minute lake loop.</p>'+action('handoff','Continue on phone')+secondary('wrist','Done')),
 watchReview:()=>watch('Approval needed','<h1>Move design review<br>to 3:30 PM?</h1><p>Notify Maya and Eli</p>'+secondary('watchDetails','Details')+'<div class="row">'+secondary('denied','Decline')+action('allowed','Allow once')+'</div>'),
 watchDetails:()=>watch('Calendar','<h1>Monday, June 8</h1><p>2 PM to 3:30 PM · New York<br>30 minutes · 2 guests</p>'+action('watchReview','Back to request')),
 allowed:()=>watch('Allowed once','<h1>Waiting for result</h1><p>The calendar has not confirmed the change.</p>'+action('confirmed','Show sample result')),
 confirmed:()=>watch('Calendar updated','<h1>Moved to 3:30 PM</h1><p>Maya and Eli were notified.</p>'+action('wrist','Done')),
 denied:()=>watch('Declined','<h1>Review stays at 2 PM</h1><p>No updates sent.</p>'+action('wrist','Done'))
}
const wristViews=['wrist','listening','prompts','reply','watchReview','watchDetails','allowed','confirmed','denied']
function openView(view){
 if(view==='workspace'||view==='handoff'){
   location.href=appearance.link('workspace.html?view='+(view==='handoff'?'watch':'brief')+(document.body.classList.contains('wire')?'&wire':''))
   return
 }
 if(['allowed','confirmed','denied'].includes(view))watchRequest=view
 if(view==='profile0'||view==='profile1'){selected=Number(view.at(-1));view='profile'}
 if(view==='activate'){active=selected;view='profile'}
 if(view==='useStudio'||view==='useHome'){active=selected=Number(view==='useStudio');view='connected'}
 if(view==='chooseStudio')view='sync'
 if(view==='synced')active=selected=1
 if(!Object.hasOwn(screen,view))view='welcome'
 const wrist=wristViews.includes(view)
 const group=wrist?'wrist':['welcome','connect','signin','scan','unreachable','connected'].includes(view)?'welcome':'gateways'
 document.querySelectorAll('nav button').forEach(btn=>btn.setAttribute('aria-pressed',btn.dataset.go===group))
 article.classList.toggle('watch',wrist)
 article.innerHTML=screen[view]()
 article.dataset.view=view
 article.scrollTop=0
 if(article.querySelector('canvas'))drawSunrise(article.querySelector('canvas'))
 if(!query.has('embed'))article.focus()
}
document.addEventListener('click',event=>{
 const target=event.target.closest('[data-go]')
 if(!target)return
 if(target.dataset.go==='connect' && ['gateways','welcome'].includes(article.dataset.view))previous=article.dataset.view
 openView(target.dataset.go)
})
const styleButton=document.querySelector('#style')
function wire(active){
 document.body.classList.toggle('wire',active)
 styleButton.textContent=active?'Color preview':'Wireframe'
}
styleButton.onclick=()=>wire(!document.body.classList.contains('wire'))
wire(query.has('wire'))
document.body.classList.toggle('embedded',query.has('embed'))
openView(query.get('view'))
