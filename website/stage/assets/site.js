// Shared by the English and Danish front pages. Each page sets `site` with its own words first.
{
const $=i=>document.getElementById(i),all=(s,r=document)=>[...r.querySelectorAll(s)];
const C={y:'#fff176',g:'#a5d6a7',b:'#81d4fa',p:'#ce93d8',s:'#f48fb1',o:'#e0e0e0'};
// site.core is the Home Page of the 8×8 starter vocabulary: label, picture, colour
const core=site.core.map(r=>r.split(', ').map(c=>{const[w,f,k]=c.split('/');return{w,f,k}}));
const meta=Object.fromEntries([...core.flat(),{w:site.say[0],f:'say',k:'g'}].map(c=>[c.w,c]));
const long=w=>w.length>7?' long':'';
const face=w=>`<img src="${site.base}assets/${meta[w].f}.webp" alt=""><b>${w}</b>`;
const tile=(w,x='',c='')=>`<div class="tile${long(w)}${c}" style="--c:${C[meta[w].k]};${x}">${face(w)}</div>`;
const folder=(n,x="",c="")=>`<div class="tile folder${long(n)}${c}" style="${x}"><b>${n}</b></div>`;
const corner=(r,c)=>core.slice(0,r).flatMap(x=>x.slice(0,c)).map(x=>x.w);

$('four').innerHTML=corner(4,4).map(w=>tile(w)).join('')+[...site.folders.slice(0,3),site.folders.at(-1)].map(n=>folder(n)).join('');
$('six').innerHTML=[0,1,4].flatMap(r=>core[r].slice(0,6)).map(c=>tile(c.w)).join('');
$('toks').innerHTML=site.say.map((w,i)=>`<span class="tok" style="--n:${i}">${face(w)}</span>`).join('');
const cell=w=>all('#six .tile').find(t=>t.textContent===w);
site.say.slice(1).forEach((w,i)=>{cell(w).classList.add('hit');cell(w).style.setProperty('--n',i+1)});
all('.tile[data-w]').forEach(t=>{t.style.setProperty('--c',C[meta[t.dataset.w].k]);t.innerHTML=face(t.dataset.w)});
$('dock').innerHTML=site.fly.map(w=>`<li>${tile(w)}</li>`).join('');
$('pile').innerHTML=site.pile.map((w,i)=>tile(w,`--r:${[-9,5,-4,11,-12,7,-6,13,-8][i]}deg;--y:${[6,-4,10,0,4,12,-2,8,2][i]}px`)).join('');
const span=(text,cls='')=>{const e=document.createElement('span');e.textContent=text;if(cls)e.className=cls;return e};
const spaced=list=>list.flatMap((e,i)=>i?[' ',e]:[e]);

// One board at three sizes. Words never change row or column, so a smaller size is the corner of a bigger one
{
 const board=$('board'),last=site.folders.length-1;
 const btnTile=(w,x='')=>`<button type="button" class="tile${long(w)}" data-word="${w}" style="--c:${C[meta[w].k]};${x}">${face(w)}</button>`;
 const btnFolder=(n,x='')=>`<button type="button" class="tile folder${long(n)}" data-folder="${n}" style="${x}"><b>${n}</b></button>`;
 board.innerHTML=core.flatMap((r,y)=>r.map((c,x)=>btnTile(c.w,`--r:${y};--x:${x}`))).join('')+site.folders.map(n=>btnFolder(n)).join('');
 const words=all('.tile:not(.folder)',board),folders=all('.folder',board);
 const setOut=(t,out)=>{t.classList.toggle('out',out);t.tabIndex=out?-1:0;t.setAttribute('aria-hidden',String(out))};
 const size=n=>{
  board.style.setProperty('--of',n);
  words.forEach((t,i)=>setOut(t,i%8>=n||(i>>3)>=n-1));
  folders.forEach((t,i)=>{t.style.setProperty('--r',n-1);t.style.setProperty('--x',i===last?n-1:i);setOut(t,i!==last&&i>=n-1)});
 };
 size(4);
 $('sizes').hidden=false;
 $('sizes').onchange=e=>{size(+e.target.value);$('now').textContent=site.sizes[e.target.value]};
 // A reloaded page can come back with another size chosen
 const kept=$('sizes').querySelector(':checked');if(kept&&kept.value!=='4')kept.dispatchEvent(new Event('change',{bubbles:true}));

 // Interactive message bar and mask mode on the live starter board
 const tryBar=$('try-bar'),tryMsg=$('try-msg'),tryClear=$('try-clear'),trySpeak=$('try-speak');
 const tools=$('board-tools'),maskBtn=$('mask-mode'),unmaskBtn=$('unmask-all');
 if(tryBar&&tools){
  tryBar.hidden=false;tools.hidden=false;
  let picked=[],masking=false;
  const renderMsg=()=>{
   tryClear.hidden=!picked.length;
   if(!picked.length){tryMsg.innerHTML=`<span class="try-hint">${site.tryHint}</span>`;return}
   tryMsg.replaceChildren(...picked.map((w,idx)=>{
    const b=document.createElement('button');b.type='button';b.className='try-pill';
    b.style.setProperty('--c',C[meta[w].k]);
    b.innerHTML=`${w} <span aria-hidden="true">×</span>`;
    b.setAttribute('aria-label',`${site.removeWord} ${w}`);
    b.onclick=()=>{picked.splice(idx,1);renderMsg()};
    return b;
   }));
  };
  const updateMaskStatus=()=>{
   const vis=all('.tile.masked:not(.out)',board).length,any=all('.tile.masked',board).length;
   unmaskBtn.hidden=!any;
   if(masking)$('now').textContent=vis?site.maskCount.replace('{n}',vis):site.maskIntro;
  };
  $('sizes').addEventListener('change',()=>{if(masking)updateMaskStatus()});
  renderMsg();
  maskBtn.onclick=()=>{
   masking=!masking;
   board.classList.toggle('masking',masking);
   maskBtn.setAttribute('aria-pressed',String(masking));
   maskBtn.textContent=site.maskToggle[+masking];
   if(masking)updateMaskStatus();
   else $('now').textContent=site.sizes[$('sizes').querySelector(':checked').value];
  };
  unmaskBtn.onclick=()=>{
   all('.tile.masked',board).forEach(t=>t.classList.remove('masked'));
   unmaskBtn.hidden=true;
   $('now').textContent=masking?site.maskIntro:site.sizes[$('sizes').querySelector(':checked').value];
  };
  board.onclick=e=>{
   const t=e.target.closest('.tile');if(!t||t.classList.contains('out'))return;
   if(masking){t.classList.toggle('masked');updateMaskStatus();return}
   if(t.classList.contains('masked'))return;
   if(t.dataset.folder){$('now').textContent=site.folderHint.replace('{name}',t.dataset.folder);return}
   if(picked.length<8){picked.push(t.dataset.word);renderMsg()}
  };
  tryClear.onclick=()=>{picked=[];renderMsg()};
  trySpeak.onclick=()=>{
   if(!picked.length){picked=[...site.demoSpeak];renderMsg()}
   const text=picked.join(' ');
   trySpeak.classList.remove('ring');void trySpeak.offsetWidth;trySpeak.classList.add('ring');
   $('now').textContent=site.spokenPrefix.replace('{text}',text);
   if('speechSynthesis' in window){
    try{speechSynthesis.cancel();const u=new SpeechSynthesisUtterance(text);u.lang=document.documentElement.lang==='da'?'da-DK':'en-US';speechSynthesis.speak(u)}catch{}
   }
  };
 }
}

// Interactive Hold / Swap message demo
{
 const btn=$('hold-swap'),act=$('hold-active'),held=$('hold-held');
 if(btn&&act&&held){
  btn.onclick=()=>{const tmp=act.textContent;act.textContent=held.textContent;held.textContent=tmp};
 }
}

// Streaming speech vs waiting for full audio, plus interactive offline fallback
{
 const demo=$('stream-demo'),replay=$('stream-replay'),offBtn=$('stream-offline');
 const usLane=demo?.querySelector('.us'),badge=$('stream-badge'),note=$('stream-note');
 const wBadge=$('wait-badge'),wNote=$('wait-note');
 const usWords=all('#words-us span'),wWords=all('#words-wait span');
 const usBar=$('bar-us'),wBar=$('bar-wait');
 if(demo&&usLane&&replay&&offBtn){
  let offline=false,timers=[],anims=[];
  const stop=()=>{timers.forEach(clearTimeout);timers=[];anims.forEach(a=>a.cancel());anims=[]};
  const at=(ms,fn)=>timers.push(setTimeout(fn,ms));
  const setWords=(list,count)=>{list.forEach((w,i)=>{w.classList.toggle('lit',i<count);w.classList.toggle('now',i===count-1)})};
  const showStatic=()=>{
   stop();
   usLane.classList.toggle('fallback',offline);
   badge.textContent=offline?site.stream.offlineBadge:site.stream.doneBadge;
   note.textContent=offline?site.stream.offlineNote:site.stream.normalNote;
   wBadge.textContent=site.stream.waitBadge;
   wNote.textContent=site.stream.waitNote;
   usBar.style.transform='scaleX(1)';wBar.style.transform='scaleX(1)';
   setWords(usWords,usWords.length);setWords(wWords,wWords.length);
   usWords.forEach(w=>w.classList.remove('now'));wWords.forEach(w=>w.classList.remove('now'));
  };
  const play=()=>{
   if(matchMedia('(prefers-reduced-motion:reduce)').matches){showStatic();return}
   stop();
   usLane.classList.remove('fallback');
   setWords(usWords,0);setWords(wWords,0);
   usBar.style.transform='scaleX(0)';wBar.style.transform='scaleX(0)';
   badge.textContent=site.stream.startBadge;
   note.textContent=site.stream.normalNote;
   wBadge.textContent=site.stream.waitBusy;
   wNote.textContent=site.stream.waitNote;
   if(!offline){
    anims.push(usBar.animate([{transform:'scaleX(0)'},{transform:'scaleX(1)'}],{delay:470,duration:1700,fill:'forwards',easing:'linear'}));
    usWords.forEach((_,i)=>at(470+i*260,()=>{if(i===0)badge.textContent=site.stream.liveBadge;setWords(usWords,i+1)}));
    at(2200,()=>{badge.textContent=site.stream.doneBadge;usWords.forEach(w=>w.classList.remove('now'))});
   }else{
    anims.push(usBar.animate([{transform:'scaleX(0)'},{transform:'scaleX(.34)'}],{delay:470,duration:580,fill:'forwards',easing:'linear'}));
    at(470,()=>{badge.textContent=site.stream.liveBadge;setWords(usWords,1)});
    at(730,()=>setWords(usWords,2));
    at(1080,()=>{
     usLane.classList.add('fallback');
     badge.textContent=site.stream.offlineBadge;
     note.textContent=site.stream.offlineNote;
     setWords(usWords,0);
     anims.push(usBar.animate([{transform:'scaleX(0)'},{transform:'scaleX(1)'}],{duration:1650,fill:'forwards',easing:'linear'}));
     usWords.forEach((_,i)=>at(i*250,()=>setWords(usWords,i+1)));
     at(1750,()=>usWords.forEach(w=>w.classList.remove('now')));
    });
   }
   anims.push(wBar.animate([{transform:'scaleX(0)'},{transform:'scaleX(1)'}],{duration:2200,fill:'forwards',easing:'linear'}));
   at(2220,()=>{wBadge.textContent=site.stream.waitLate});
   wWords.forEach((_,i)=>at(2220+i*250,()=>setWords(wWords,i+1)));
   at(3820,()=>{wBadge.textContent=site.stream.waitBadge;wWords.forEach(w=>w.classList.remove('now'))});
  };
  showStatic();
  replay.onclick=play;
  offBtn.onclick=()=>{
   offline=!offline;
   offBtn.setAttribute('aria-pressed',String(offline));
   offBtn.textContent=site.stream.offToggle[+offline];
   play();
  };
  if(!matchMedia('(prefers-reduced-motion:reduce)').matches){
   new IntersectionObserver((e,o)=>{if(e[0].isIntersecting){o.disconnect();play()}},{threshold:.45}).observe(demo);
  }
 }
}

const calm=matchMedia('(prefers-reduced-motion:reduce)');calm.addEventListener('change',()=>location.reload());
if(!calm.matches){
 const root=document.documentElement;root.classList.add('move');
 const clamp=(v,a=0,b=1)=>Math.min(b,Math.max(a,v)),ease=t=>t*t*(3-2*t),mix=(a,b,t)=>a+(b-a)*t;
 // The message types itself once
 {const say=$('say');let n=0;say.replaceChildren(...spaced(say.textContent.split(' ').map(w=>{const word=span('','w');word.append(...[...w].map(c=>{const e=span(c,'c');e.style.setProperty('--n',n++);return e}));n++;return word})));say.querySelector('.w:last-child .c:last-child').classList.add('end');say.parentElement.style.setProperty('--len',n)}
 // Three words lift off the symbol board and land in the message bar
 const from=site.fly.map(cell),to=all('#dock li');
 $('air').innerHTML=site.fly.map(w=>tile(w)).join('');
 const flyers=all('#air .tile'),loud=all('#loud span'),figs=all('.row figure'),wide=matchMedia('(min-width:1101px)');
 const box=e=>{let x=0,y=0,n=e;while(n){x+=n.offsetLeft;y+=n.offsetTop;n=n.offsetParent}return{x,y,w:e.offsetWidth,h:e.offsetHeight}};
 let due=0;
 const frame=()=>{due=0;const H=innerHeight,Y=scrollY,tell=$('tell').getBoundingClientRect();
  flyers.forEach((f,i)=>{const a=box(from[i]),b=to[i].getBoundingClientRect(),t=ease(clamp((H*(1-i*.08)-tell.top)/(H*.86)));
   const s=mix(a.w,b.width,t)/150,h=150*mix(a.h/a.w,1,t);
   const x=mix(a.x+a.w/2,b.left+b.width/2,t)+Math.sin(t*Math.PI)*[-60,40,-30][i]*innerWidth/1360,y=mix(a.y-Y+a.h/2,b.top+b.width/2,t);
   f.style.visibility=t>0&&!(b.bottom<-60&&t===1)?'visible':'hidden';f.style.height=h+'px';f.style.setProperty('--f',mix(18,19,t)+'cqw');
   f.style.transform=`translate(${x-75}px,${y-h/2}px) rotate(${Math.sin(t*Math.PI)*[-50,40,60][i]}deg) scale(${s})`});
  const p=clamp(-tell.top/(tell.height-H)),said=clamp((p-.14)/.4);
  $('push').classList.toggle('ring',p>.08&&p<.62);$('push').style.scale=p>.05&&p<.11?.88:1;
  loud.forEach((e,i)=>{const t=ease(clamp(said*3-i));e.style.opacity=mix(.2,1,t);e.style.transform=`translateY(${mix(.12,0,t)}em)`});
  const r=ease(clamp((p-.66)/.16));$('back').style.opacity=r;$('back').style.transform=`translateX(${mix(140,0,r)}px) rotate(${mix(10,2,r)}deg)`;
  if(wide.matches){const g=$('fan').getBoundingClientRect(),k=1-clamp((H-g.top)/(H*1.05));figs.forEach((e,i)=>{e.style.translate=`0 ${ease(k)*(60+i*50)}px`})}else figs.forEach(e=>{e.style.translate=''});
 };
 const ask=()=>{due||=requestAnimationFrame(frame)};
 addEventListener('scroll',ask,{passive:true});addEventListener('resize',ask);document.fonts?.ready.then(ask);frame();
 $('hold').onclick=e=>{const on=$('press').classList.toggle('stop');e.target.setAttribute('aria-pressed',on);e.target.textContent=site.hold[+on]};
 // Each voice takes a turn when the text comes into view
 new IntersectionObserver(e=>$('voices').classList.toggle('talk',e[0].isIntersecting),{threshold:.6}).observe($('voices'));
 // The last tiles drop into a pile
 new IntersectionObserver((e,o)=>{if(!e[0].isIntersecting)return;o.disconnect();[...$('pile').children].forEach((t,i)=>t.animate([{transform:`translateY(-${innerHeight*.8}px) rotate(${i%2?70:-60}deg)`,opacity:0,easing:'cubic-bezier(.5,0,.9,.6)'},{opacity:1,offset:.15,easing:'cubic-bezier(.5,0,.9,.6)'},{transform:'none',offset:.62,easing:'ease-out'},{transform:'translateY(-26px) rotate(4deg)',offset:.78,easing:'ease-in'},{transform:'none'}],{duration:900,delay:(i*5%9)*80,fill:'backwards'}))},{threshold:.4}).observe($('pile'));
}
}
