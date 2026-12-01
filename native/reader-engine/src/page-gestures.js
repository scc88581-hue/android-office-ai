/** Freeze the visible chapter layout for the moving cover. Keep scripts and bridge handlers in the live reader. */
function copyPage() {
 const sheet=document.createElement('div');
 Object.assign(sheet.style,{position:'fixed',inset:'0',overflow:'hidden',pointerEvents:'none',
  zIndex:'20',background:document.body.style.background||'white'});
 document.body.append(sheet);
 for(const source of document.querySelectorAll('#reader iframe')){
  const rect=source.getBoundingClientRect(),doc=source.contentDocument;
  if(!doc?.body||rect.right<=0||rect.left>=innerWidth||rect.bottom<=0||rect.top>=innerHeight)continue;
  const frame=document.createElement('iframe');
  Object.assign(frame.style,{position:'absolute',border:'0',left:rect.left+'px',top:rect.top+'px',
   width:rect.width+'px',height:rect.height+'px',pointerEvents:'none'});
  sheet.append(frame);
  const copy=frame.contentDocument;
  for(const attr of doc.documentElement.attributes)copy.documentElement.setAttribute(attr.name,attr.value);
  for(const node of doc.head.querySelectorAll('base,style,link[rel="stylesheet"]'))copy.head.append(copy.importNode(node,true));
  const body=copy.importNode(doc.body,true);
  body.querySelectorAll('script,iframe').forEach(n=>n.remove());
  copy.body.replaceWith(body);
 }
 return sheet;
}

export function installPageGestures(reader,mode,count,rtl,verticalWriting) {
 const bound=new WeakSet();
 let gesture=null, overlay=null, animationTimer=0;
 const navigate=(index,page)=>reader.navigation.goToPageOfSpineItem({spineItemId:String(index),pageIndex:page,animation:false});
 function moveCover(g,dx){
  const x=Math.min(innerWidth,Math.max(0,dx*g.sign));
  if(g.sign<0)overlay.style.transform='translateX('+(-x)+'px)';
  else document.getElementById('reader').style.transform='translateX('+(x-innerWidth)+'px)';
 }
 function cleanup(){
  clearTimeout(animationTimer);
  overlay?.remove();overlay=null;
  const root=document.getElementById('reader');
  root.style.transition='';root.style.transform='';root.style.zIndex='';root.style.position='';
 }
 function finish(commit){
  const g=gesture;gesture=null;
  if(!g?.moving)return;
  const root=document.getElementById('reader');
  if(mode==='SLIDE'){
   if(!verticalWriting)reader.navigation.panNavigator.stop({x:g.dx,y:0});
   reader.navigation.goToAbsolutePageIndex({absolutePageIndex:g.absolute+(commit?g.step:0),animation:true});
  }else{
   const layer=g.sign<0?overlay:root;
   layer.style.transition='transform 160ms ease-out';
   moveCover(g,commit?g.sign*innerWidth:0);
   animationTimer=setTimeout(()=>{
    if(!commit)navigate(g.index,g.page);
    requestAnimationFrame(cleanup);
   },165);
  }
 }
 return win=>{
  const doc=win.document;
  if(bound.has(doc))return;
  bound.add(doc);
  doc.addEventListener('touchstart',e=>{
   if(gesture)finish(false);
   if(overlay||e.touches.length!==1||e.target.closest?.('.sel-handle')||window.hasReaderSelection())return;
   const t=e.touches[0];
   gesture={x:t.screenX,y:t.screenY,time:performance.now(),dx:0,moving:false};
  },{passive:true});
  doc.addEventListener('touchmove',e=>{
   const g=gesture;if(!g)return;
   if(e.touches.length!==1||win.press?.active||window.hasReaderSelection()){finish(false);return;}
   const dx=e.touches[0].screenX-g.x,dy=e.touches[0].screenY-g.y;
   if(!g.moving){
    if(Math.abs(dy)>10&&Math.abs(dy)>Math.abs(dx)){gesture=null;return;}
    if(Math.abs(dx)<10||Math.abs(dx)<Math.abs(dy)*1.3)return;
    const edge=reader.pagination.state.begin;
    g.index=edge.spineItemIndex;g.page=edge.pageIndexInSpineItem;g.absolute=edge.absolutePageIndex;g.sign=Math.sign(dx);
    g.step=rtl?g.sign:-g.sign;
    if(g.index==null||g.page==null||g.absolute==null|| (g.step<0&&g.index===0&&g.page===0)||
      (g.step>0&&g.index===count-1&&g.page>=edge.numberOfPagesInSpineItem-1)){gesture=null;return;}
    g.moving=true;win.cancelPress?.();
    if(mode==='SLIDE'){if(!verticalWriting)reader.navigation.panNavigator.start({x:0,y:0});}
    else{
     overlay=copyPage();
     if(g.sign>0){
      const root=document.getElementById('reader');
      root.style.position='relative';root.style.zIndex='21';root.style.transform='translateX(-100%)';
     }
     if(verticalWriting)reader.navigation.goToAbsolutePageIndex({absolutePageIndex:g.absolute+g.step,animation:false});
     else window.readerTurn(g.sign<0?1:-1);
    }
   }
   e.preventDefault();
   g.dx=g.sign*Math.max(0,Math.min(innerWidth,dx*g.sign));
   if(mode==='SLIDE'){if(!verticalWriting)reader.navigation.panNavigator.panMoveTo({x:g.dx,y:0});}
   else moveCover(g,g.dx);
  },{passive:false});
  doc.addEventListener('touchend',e=>{
   const g=gesture;
   if(g?.moving){e.preventDefault();win.suppressClickUntil=Date.now()+350;}
   finish(g?.moving&&(Math.abs(g.dx)>innerWidth*.22||(Math.abs(g.dx)>32&&performance.now()-g.time<320)));
  },{passive:false});
  doc.addEventListener('touchcancel',()=>finish(false));
 };
}
