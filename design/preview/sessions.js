// The picker affects history and the next draft. A chat owns its project ID.
const projects=[
 {id:'personal',name:'Personal',cwd:'/home/demo/personal'},
 {id:'companion',name:'Companion app',cwd:'/home/demo/dev/hermes-companion'}
]
const projectById=id=>projects.find(p=>p.id===id)
let archivedOnly=false
function syncPicker(){
 const scoped=gateway.supports('projects') && project.value
 const canCreate=scoped && gateway.supports('scope')
 $('.compose span').textContent=canCreate?'New chat in '+projectById(scoped).name:'New chat'
 $('.filterHint').hidden=!scoped || canCreate
 const archive=$('.archiveView')
 archive.hidden=!data.some(item=>item.archived)
 archive.textContent=archivedOnly?'Back to chats':'Archived chats'
}
function updateHeading(i){
 const item=data[i],thread=threads[i]
 thread.querySelector('.bar strong').textContent=item.title
 const title=thread.querySelector('.compact-title')
 if(title)title.textContent=item.title
 const info=thread.querySelector('.sessionInfo')
 const group=projectById(item.project)
 const visible=gateway.supports('projects')
 info.querySelector('span').textContent=[
   visible?group?.name||'Gateway default':'Home gateway',
   item.archived?'Archived':item.time
 ].join(' · ')
 info.setAttribute('aria-label','Chat details, '+info.textContent)
 thread.querySelector('form').hidden=!!item.archived
 thread.querySelector('.suggestions').hidden=!!item.archived
}
function renameChat(i){
 const item=data[i]
 showSheet('Rename chat',[])
 const field=document.createElement('input')
 field.className='renameField'
 field.setAttribute('aria-label','Chat title')
 field.value=item.title
 const save=document.createElement('button')
 save.textContent='Save title'
 field.oninput=()=>save.disabled=!field.value.trim()
 field.onkeydown=e=>{if(e.key==='Enter'&&!e.isComposing)save.click()}
 save.onclick=()=>{
   if(!gateway.supports('rename') || !field.value.trim())return
   item.title=field.value.trim()
   const task=tasks.find(t=>t.id===i)
   if(i && task)task.title=item.title
   updateHeading(i)
   renderTasks()
   dialog.close()
 }
 dialog.append(field,save)
 field.focus()
 field.select()
}
function chatDetails(i){
 const item=data[i],group=projectById(item.project)
 const options=[['Home gateway']]
 if(gateway.supports('projects')){
   if(group)options.push([group.name+' · '+group.cwd],['Show project chats',()=>{
     project.value=group.id
     search.value=''
     archivedOnly=!!item.archived
     renderList()
     if(root.dataset.layout==='cover')threads[i].querySelector('.menu').click()
   }])
   else options.push(['Gateway default'])
 }
 const draft=item.note==='Draft'
 const busy=tasks.some(t=>t.id===i && ['pending','running'].includes(t.state)) || threads[i].querySelector('[aria-label="Stop reply"]')
 if(draft)options.push(['Send a message to start this chat.'])
 else if(busy || (!i && decision==='unknown'))options.push(['Finish the current turn before managing this chat.'])
 else {
   if(!item.archived && gateway.supports('rename'))options.push(['Rename chat',()=>renameChat(i)])
   if(gateway.supports('archive'))options.push([item.archived?'Restore chat':'Archive chat',()=>{
     item.archived=!item.archived
     archivedOnly=item.archived
     search.value=''
     if(project.value!==item.project)project.value=''
     updateHeading(i)
     renderList()
   }])
 }
 showSheet(item.title,options)
}
let alerts=true
function notifyChat(i,label){
 if(!alerts || (current===i && !threads[i].hidden) || gateway.offline())return
 const box=$('.notice')
 box.hidden=false
 box.dataset.chat=i
 box.querySelector('.openNotice').textContent=label+' · '+data[i].title
 box.querySelector('.openNotice').onclick=()=>{
   select(i)
   if(!i && decision==='pending')reviewChange()
   else threads[i].querySelector('.scroll').scrollTop=threads[i].querySelector('.scroll').scrollHeight
 }
}
