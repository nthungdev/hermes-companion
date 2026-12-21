// Local display settings. The preview uses a seed instead of reading device wallpaper.
const appearance=(()=>{
 const root=document.documentElement
 const query=new URLSearchParams(location.search)
 const bar=document.createElement('div')
 bar.className='appearance'
 bar.innerHTML=`
  <label>Theme <select aria-label="Theme">
    <option value="dark">Midnight</option><option value="light">Light</option>
    <option value="black">Pure black</option><option value="system">System</option>
  </select></label>
  <label><input type="checkbox"> Dynamic color</label>
  <label class="seed" title="Choose a color to simulate a wallpaper palette">
    <input type="color" aria-label="Wallpaper color" value="#008978"> Seed
  </label>`
 document.querySelector('header').after(bar)
 const mode=bar.querySelector('select')
 const dynamic=bar.querySelector('[type=checkbox]')
 const seed=bar.querySelector('[type=color]')
 const lightSystem=matchMedia('(prefers-color-scheme: light)')
 const validSeed=/^#[0-9a-f]{6}$/i
 if([...mode.options].some(o=>o.value===query.get('theme')))mode.value=query.get('theme')
 if(validSeed.test(query.get('seed'))){
   dynamic.checked=true
   seed.value=query.get('seed')
 }
 function link(path){
   const url=new URL(path,location.href)
   if(mode.value!=='dark')url.searchParams.set('theme',mode.value)
   if(dynamic.checked)url.searchParams.set('seed',seed.value)
   return url.href
 }
 function update(){
   const light=mode.value==='light'||(mode.value==='system'&&lightSystem.matches)
   root.dataset.mode=light?'light':mode.value==='black'?'black':'dark'
   root.toggleAttribute('data-dynamic',dynamic.checked)
   seed.parentElement.hidden=!dynamic.checked
   const enabled=dynamic.checked?window.materialRoles(seed.value,light):{}
   for(const name of ['background','sidebar','panel','separator','selection','text','secondary','action','on-action','focus']){
     const value=name==='background'&&mode.value==='black'?'#000000':enabled[name]
     if(value)root.style.setProperty('--phone-'+name,value)
     else root.style.removeProperty('--phone-'+name)
   }
   document.querySelectorAll('a[href]').forEach(anchor=>{
     const url=new URL(anchor.href)
     if(!/\/(workspace|setup)\.html$/.test(url.pathname))return
     url.searchParams.delete('seed')
     url.searchParams.delete('theme')
     anchor.href=link(url.href)
   })
 }
 bar.oninput=update
 lightSystem.addEventListener('change',update)
 update()
 return {link}
})()
