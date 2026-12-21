// Seeded illustrations keep the same composition across reloads.
function drawArt(canvas, kind) {
  const ctx = canvas.getContext('2d')
  let seed = 17
  const random = () => (seed = seed * 16807 % 2147483647) / 2147483647
  const {sin,cos,PI} = Math
  const dot = (x,y,r,color) => {
    ctx.fillStyle=color
    ctx.beginPath()
    ctx.arc(x,y,r,0,2*PI)
    ctx.fill()
  }
  ctx.scale(2,2)
  if(kind==='a'){
    const night = document.documentElement.classList.contains('combined')
    const ridges = night ? ['#6971d0','#464fad','#30378e','#202566','#111443'] :
      ['#eac8a2','#d9a479','#b26e4b','#814c36','#432e26']
    if(night){
      const sky=ctx.createLinearGradient(0,0,0,110)
      sky.addColorStop(0,'#060725')
      sky.addColorStop(1,'#747fff')
      ctx.fillStyle=sky
      ctx.fillRect(0,0,380,170)
      for(let i=0;i<100;i++)dot(random()*380,random()*74,random()*.8,'#ffffff99')
    }
    dot(249,64,38,night?'#e4e8ff':'#ef6a35')
    for(let i=0;i<100;i++){
      const x=random()*380, y=random()*90
      ctx.fillStyle='#fff7e766'
      ctx.fillRect(x,y,random()*55,.6)
    }
    for(let j=0;j<5;j++){
      for(let x=0;x<380;x+=.5){
        const y=63+j*20+sin(x*.018+j*2)*16+cos(x*.04+j)*5+sin(x*.13)*1.5+random()*2
        ctx.fillStyle=ridges[j]
        ctx.fillRect(x,y,1,170)
        for(let k=0;k<10;k++){
          ctx.fillStyle=night?'#c3cdff24':'#fff5d43a'
          ctx.fillRect(x,y+random()*35,.6,random()*3)
        }
        if(j>1 && random()<.21){
          ctx.fillStyle=ridges[j]
          const h=random()**3*(j===4?35:14)
          for(let n=0;n<h;n++){
            const w=n*.15*random()
            ctx.fillRect(x-w,y-h+n,w*2,1.2)
          }
        }
      }
    }
    ctx.strokeStyle=night?'#ced6ff':'#462916'
    for(const [x,y,s] of [[125,43,1],[103,34,.7],[145,30,.55]]){
      ctx.beginPath()
      ctx.moveTo(x-8*s,y-4*s)
      ctx.quadraticCurveTo(x-2*s,y-4*s,x,y)
      ctx.quadraticCurveTo(x+2*s,y-6*s,x+8*s,y-6*s)
      ctx.stroke()
    }
    for(let i=0;i<35000;i++) {
      ctx.fillStyle=night?'#adc0ff0f':random()<.5?'#fff9de33':'#49170011'
      ctx.fillRect(random()*380,random()*170,.8,.8)
    }
  } else {
    ctx.globalCompositeOperation='lighter'
    for(let i=0;i<160;i++){
      const t=i/160
      ctx.beginPath()
      for(let k=0;k<=500;k++){
        const a=2*PI*k/500
        const r=75+17*sin(3*a+t*5)+9*cos(2*a-t*5)+7*sin(5*a+t*2)
        ctx.lineTo(190+r*cos(a),123+r*sin(a))
      }
      ctx.closePath()
      ctx.lineWidth=.62
      ctx.strokeStyle=t<.5?'#8561ff66':'#42bcff66'
      ctx.stroke()
    }
    for(let k=0;k<15000;k++){
      const a=random()*PI*2, r=81+sin(3*a)*14+(random()-.5)**3*330
      dot(190+r*cos(a),123+r*sin(a),random()*.74,a<PI?'#5fbaff99':'#a887ffa8')
    }
  }
}

// Morning brief. A bright inlet between layered hills, with mirrored sun flecks.
function drawSunrise(canvas){
 const c=canvas.getContext('2d')
 const {sin,cos}=Math
 let seed=307
 const rand=()=> (seed=seed*16807%2147483647)/2147483647
 c.scale(2,2)
 const sky=c.createLinearGradient(0,0,0,170)
 for(const [at,color] of [[0,'#89bcff'],[.29,'#ffd3ba'],[.55,'#ffba7d'],[.56,'#ffe1ae'],[1,'#649adb']])sky.addColorStop(at,color)
 c.fillStyle=sky
 c.fillRect(0,0,380,170)
 const halo=c.createRadialGradient(229,66,15,229,66,102)
 halo.addColorStop(0,'#fff2ac')
 halo.addColorStop(1,'#fff3bb00')
 c.fillStyle=halo
 c.fillRect(0,0,380,94)
 c.fillStyle='#fffee0'
 c.beginPath()
 c.arc(229,64,25,0,2*Math.PI)
 c.fill()
 for(let i=0;i<160;i++){
   c.fillStyle='#fffbe55c'
   const x=rand()*400-30
   const y=29+sin(x/30)*7+rand()**3*30
   c.fillRect(x,y,rand()*43,rand()*1.4)
 }
 for(let j=0;j<4;j++){
   const floor=95+j*6
   const color=['#ce8e96','#977da2','#6577a4','#3c568c'][j]
   for(let x=0;x<380;x+=.5){
     const y=89+j*12-Math.abs(x-230)*(.16+j*.035)+sin(x/26+j*2)*8+cos(x/11+j)*3+rand()*1.6
     if(y>=floor)continue
     c.fillStyle=color
     c.fillRect(x,y,1,floor-y)
     c.fillStyle=color+'60'
     c.fillRect(x,floor,1,(floor-y)*.64)
   }
 }
 for(let i=0;i<1700;i++){
   const y=rand()*75
   const x=rand()*380
   c.fillStyle=Math.abs(x-225)<rand()*(12+y*.6)?'#fffbdcce':rand()<.5?'#fff2c954':'#374b9f22'
   c.fillRect(x,95+y,rand()*(3+y*.14),.3+rand())
 }
 for(let x=0;x<380;x+=.5){
   const y=179-Math.max(0,130-x)*.51-Math.max(0,x-275)*.67+sin(x*.12)*3
   c.fillStyle='#253963'
   c.fillRect(x,y,1,50)
   if(rand()<.18){
     const h=rand()**2*32+5
     for(let i=0;i<h;i++){
       const w=i*.16*(.5+rand())
       c.fillRect(x-w,y-h+i,w*2,1.5)
     }
   }
 }
 c.strokeStyle='#46426a'
 for(const [x,y,r] of [[110,51,6],[129,44,4],[147,49,3],[96,41,3]]){
   c.beginPath()
   c.moveTo(x-r,y-r*.4)
   c.quadraticCurveTo(x-2,y-r*.4,x,y)
   c.quadraticCurveTo(x+1,y-r*.7,x+r,y-r*.8)
   c.stroke()
 }
 for(let i=0;i<38000;i++){
   c.fillStyle=rand()<.5?'#27265d12':'#fffce524'
   c.fillRect(rand()*380,rand()*170,.7,.7)
 }
}
