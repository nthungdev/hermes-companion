// Both modes use the same request and decision buttons.
function setupStudy(section, scroll) {
  const find = selector => section.querySelector(selector)
  const article = find('article')
  const brief = find('.scroll > p')
  const change = find('.change')
  const voiceButton = find('.voice')

  find('.label').remove()
  find('.intro').insertAdjacentHTML('beforebegin', `
    <div class="session">
      <canvas width="760" height="492" aria-hidden="true"></canvas>
      <small>Simulated voice</small>
      <p aria-live="polite">Your review overlaps with the dentist. Everyone is free at 3:30. Should I move it?</p>
    </div>`)
  drawArt(find('.session canvas'),'b')
  find('.bar').insertAdjacentHTML('beforeend',button('close','Return to brief'))
  find('.info').innerHTML=`
    <div class="audit">
      <div>${icon('check')}<div>Checked 3 calendars<br><span>You, Maya Chen and Eli Park</span></div></div>
      <div>${icon('check')}<div>Found 30 minutes together<br><span>June 8, 3:30 PM to 4 PM · New York</span></div></div>
      <div>${icon('calendar')}<div class="effect">Maya and Eli will receive an update.</div></div>
    </div>
    <details class="args"><summary>Tool details ${icon('down')}</summary>
      <code>calendar.update_event</code>
      <pre>{
  "event": "Design review",
  "start": "15:30",
  "duration_minutes": 30,
  "notify_guests": true
}</pre>
    </details>`
  find('.args').ontoggle=scroll
  function setVoice(active) {
    article.classList.toggle('speaking', active)
    find('.bar strong').textContent=active?'Hermes Voice':'Hermes'
    find('input').placeholder=active?'Type instead…':'Ask Hermes…'
    find('.scroll').scrollTop=0
    if(change.open)scroll()
    voiceButton.setAttribute('aria-pressed',String(active))
    if(active)find('.bar .close').focus()
    else voiceButton.focus()
  }
  function endVoice(){
    if(article.classList.contains('speaking'))setVoice(false)
  }
  find('.bar .close').onclick=endVoice
  return {
    endVoice,
    toggleVoice(){setVoice(!article.classList.contains('speaking'))},
    complete(approved,choice){
      brief.textContent=approved?'Your design review now starts at 3:30 PM. You have 45 minutes after your dentist appointment.':'Your 2 PM design review still overlaps with your dentist appointment.'
      find('.session p').textContent=choice
      find('.session small').textContent=approved?'Simulated · Approved':'Simulated · Declined'
      change.classList.add('finished')
      find('.args').open=false
      find('.effect').textContent=approved?'Calendar updated. Maya and Eli were notified.':'Update declined. Nobody was notified.'
      find('.args summary').firstChild.textContent='Requested tool details '
      find('.change small').innerHTML=icon('check')+(approved?'Approved once':'Declined')+icon('down')
      change.querySelector('summary').focus()
    }
  }
}
