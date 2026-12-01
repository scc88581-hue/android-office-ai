import {installParallelReading} from './parallel-reading.js';
import {installSingleReading} from './single-reading.js';
import {installPageGestures} from './page-gestures.js';
import {installContinuousLocation} from './continuous-location.js';
// Product extensions around Prose. No chapter stitching or scroll-window management here.
export function openReader(createReader, boot) {
 const paged=boot.turnMode==='SLIDE'||boot.turnMode==='COVER';
 const translations={}, notes=new Map();
 let reader,style={},mode=boot.mode||'original',selectionIndex=null,ready=false,activeIndex=boot.index;
 let reportTimer,layoutTimer;
 let scrolling=false,settleTimer;
 const deferred=new Map();
 const configureMode=win=>{
  if(mode==='parallel')installParallelReading(win,paged);else installSingleReading(win,mode);
  win.trSetMode(mode);
 };
 let starting=false;
 const finishStartup=()=>{
  if(ready||starting)return;
  starting=true;
  let previous=-1,stable=0;
  const check=()=>{
   const item=loaded().find(x=>x.index===boot.index);
   const height=item?.frame.clientHeight||0;
   if(height>0&&(paged||Math.abs(height-item.win.document.body.scrollHeight)<40)&&height===previous)stable++;else stable=0;
   previous=height;
   if(stable<2){requestAnimationFrame(check);return;}
   activeIndex=boot.index;ready=true;
   const pos=boot.position;
   if(pos?.pid)restoreText(pos);
   else window.scrollToRatio(boot.ratio||0);
   bridge('onReady');schedule();
  };
  requestAnimationFrame(check);
 };
 const restoreText=pos=>{
   return navigate(pos.index,doc=>{
    const source=doc.querySelector('[data-pid="'+CSS.escape(pos.pid)+'"]');
    const translation=doc.querySelector('.tr-block[data-for="'+CSS.escape(pos.pid)+'"]');
    const wantsTranslation=mode==='translation'||(mode==='parallel'&&pos.translated);
    const block=wantsTranslation&&translation?.getClientRects().length?translation:source;
    if(!block)return undefined;
    const walker=doc.createTreeWalker(block,4);
    const sameText=Boolean(pos.translated)===(block===translation);
    let offset=sameText?(pos.offset||0):Math.floor((pos.fraction||0)*block.textContent.length);
    offset=Math.min(offset,Math.max(0,block.textContent.length-1));
    let text;
    while((text=walker.nextNode())){
     if(offset<text.length)return {node:text,offset};
     offset-=text.length;
    }
    return {node:block};
   });
 };
 const ratioTarget=(index,ratio)=>{let pid;return {type:'selector',value:{spineItem:index,find:doc=>{
  if(pid){const node=doc.querySelector('[data-pid="'+CSS.escape(pid)+'"]');if(node)return {node};}
  const y=Math.max(0,doc.body.scrollHeight-innerHeight)*Math.max(0,Math.min(1,ratio));
  const nodes=[...doc.querySelectorAll('[data-pid],.tr-block')].filter(n=>n.getBoundingClientRect().height>0);
  const node=nodes.find(n=>n.getBoundingClientRect().bottom>=y)||nodes.at(-1);
  if(doc.body.scrollHeight>innerHeight)pid=node?.dataset.pid||node?.dataset.for;
  return node?{node}:undefined;
 }}};};
 const navigate=(index,find)=>reader.navigation.navigate({target:{type:'selector',value:{spineItem:index,find}},animation:false});
 const bridge=(name,arg='')=>window.ReaderBridge?.[name]?.(String(arg));
 const frames=()=>[...document.querySelectorAll('iframe')].filter(f=>f.contentDocument?.querySelector('#content'));
 const loaded=()=>frames().map(f=>({frame:f,win:f.contentWindow,index:f.contentWindow.readerEngineChapter})).filter(x=>Number.isInteger(x.index));
 const callAll=(name,...args)=>loaded().forEach(({win})=>win[name]?.(...args));
 const visibleRect=(frame,node)=> {
  const f=frame.getBoundingClientRect();
  return [...node.getClientRects()].some(r=>r.width>0&&r.height>0&&
   f.left+r.right>0&&f.left+r.left<innerWidth&&f.top+r.bottom>0&&f.top+r.top<innerHeight);
 };
 const visibleBookmark=(anchors,frame,doc,index)=>{
  for(const anchor of anchors){
   if(anchor.index!==index||!anchor.pid)continue;
   const selector=anchor.translated?'.tr-block[data-for=':'[data-pid=';
   const block=doc.querySelector(selector+'"'+CSS.escape(anchor.pid)+'"]');
   if(!block||!visibleRect(frame,block))continue;
   const walker=doc.createTreeWalker(block,4), f=frame.getBoundingClientRect();
   let text, offset=anchor.offset||0;
   while((text=walker.nextNode())){
    if(offset<text.length){
     const range=doc.createRange();range.setStart(text,offset);range.setEnd(text,offset+1);
     if([...range.getClientRects()].some(r=>r.width&&r.height&&f.left+r.right>0&&f.left+r.left<innerWidth&&f.top+r.bottom>0&&f.top+r.top<innerHeight))return anchor.id;
     break;
    }
    offset-=text.length;
   }
  }
  return undefined;
 };
 window.readerPosition=(anchors=[])=>{
  const edge=reader.pagination.state.begin;
  const pageInfo=paged ? {page:edge.pageIndexInSpineItem,count:edge.numberOfPagesInSpineItem,mode,width:innerWidth,height:innerHeight} : {};
  let scrollFallback=null;
  const visibleFrames=loaded().filter(({frame,index})=>{
   const f=frame.getBoundingClientRect();
   return (!paged||index===edge.spineItemIndex)&&f.right>0&&f.left<innerWidth&&f.bottom>0&&f.top<innerHeight;
  });
  let bookmark;
  if(anchors.length)for(const {frame,win,index} of visibleFrames){
   bookmark=visibleBookmark(anchors,frame,win.document,index);
   if(bookmark)break;
  }
  for(const {frame,win,index} of visibleFrames){
   const f=frame.getBoundingClientRect();
   if(!paged&&!scrollFallback)scrollFallback={index,ratio:Math.min(1,Math.max(0,-f.top/Math.max(1,f.height-innerHeight)))};
   const doc=win.document;
   const block=[...doc.querySelectorAll('[data-pid],.tr-block[data-for]')].find(n=>visibleRect(frame,n));
   if(!block)continue;
   const pid=block.dataset.pid||block.dataset.for;
   const walker=doc.createTreeWalker(block,4);
   let text,offset=0;
   while((text=walker.nextNode())){
    const range=doc.createRange();range.selectNodeContents(text);
    const rect=[...range.getClientRects()].find(r=>r.width>0&&r.right+f.left>0&&r.left+f.left<innerWidth&&r.bottom+f.top>0&&r.top+f.top<innerHeight);
    if(rect){
     const caret=doc.caretRangeFromPoint(Math.max(rect.left+1,1-f.left),Math.max(rect.top+rect.height/2,1-f.top));
     if(caret?.startContainer===text)offset+=caret.startOffset;
     break;
    }
    offset+=text.length;
   }
   return {...pageInfo,index,pid,offset,visibleBookmark:bookmark,translated:!block.dataset.pid,fraction:offset/Math.max(1,block.textContent.length)};
  }
  if(paged&&Number.isInteger(edge.pageIndexInSpineItem))return {...pageInfo,index:edge.spineItemIndex};
  return scrollFallback;
 };
 const restoreSearch=pos=>navigate(pos.index,doc=>{
  let base=0, best, distance=Infinity, fallback;
  const needle=(pos.searchText||'').replace(/\s+/gu,' ');
  for(const block of doc.querySelectorAll('[data-pid]')){
   const walker=doc.createTreeWalker(block,4), units=[];
   let text='', node, length=0, previousSpace=false, lastUnit;
   while((node=walker.nextNode())){
    for(let offset=0;offset<node.length;){
     const cp=String.fromCodePoint(node.data.codePointAt(offset));
     const space=/\s/u.test(cp);
     if(!space||!previousSpace){
      const value=space?' ':cp;
      text+=value;
      lastUnit={node,offset,point:length++};
      for(let i=0;i<value.length;i++)units.push(lastUnit);
      if(!fallback&&base+lastUnit.point>=pos.searchOffset)fallback=lastUnit;
     }
     previousSpace=space;
     offset+=cp.length;
    }
   }
   if(!fallback&&pos.searchOffset<=base+length)fallback=lastUnit||{node:block};
   if(needle)for(let i=text.indexOf(needle);i>=0;i=text.indexOf(needle,i+needle.length)){
    const delta=Math.abs(base+units[i].point-pos.searchOffset);
    if(delta===0)return units[i];
    if(delta<distance){best=units[i];distance=delta;}
   }
   base+=length+1;
  }
  return best||fallback;
 });
 window.restoreBookmark=pos=>{
  if(Number.isInteger(pos.searchOffset)){restoreSearch(pos);return;}
  const edge=reader.pagination.state.begin;
  if(paged&&Number.isInteger(pos.page)&&(!pos.pid||(pos.mode===mode&&pos.count===edge.numberOfPagesInSpineItem&&pos.width===innerWidth&&pos.height===innerHeight))){
   reader.navigation.goToPageOfSpineItem({spineItemId:String(pos.index),pageIndex:Math.min(pos.page,Math.max(0,edge.numberOfPagesInSpineItem-1)),animation:false});
  }else if(pos.pid)restoreText(pos);
  else window.scrollToRatio(pos.ratio??(pos.count>1?pos.page/(pos.count-1):0));
 };
 const clear=()=>{selectionIndex=null;callAll('clearLive');callAll('clearSelection');};
 const paintBackground=bg=>{
  if(!bg)return;
  document.body.style.background=bg;
  document.querySelectorAll('[data-prose-reader-id]').forEach(el=>el.style.setProperty('--prose-reader-theme-background-color',bg,'important'));
 };
 const reflow=()=>{clearTimeout(layoutTimer);layoutTimer=setTimeout(()=>reader?.layout(),70);};
 const findPid=pid=>loaded().map(x=>({...x,node:x.win.srcOf(pid)})).find(x=>x.node);
 // A partially clipped paragraph has already been read. Changing its height
 // would move everything below it, so keep late answers cached until revisited.
 const canWrite=pid=>{
  if(!ready)return true;
  if(scrolling)return false;
  const item=findPid(pid);if(!item)return false;
  const node=item.node.getBoundingClientRect().height?item.node:item.win.trOf(pid);
  if(!node)return false;
  if(paged)return visibleRect(item.frame,node);
  const rect=node.getBoundingClientRect();
  const walker=node.ownerDocument.createTreeWalker(node,4);
  let text;while((text=walker.nextNode())&&!text.textContent.trim()){}
  let firstTop=rect.top;
  if(text){const range=node.ownerDocument.createRange();range.setStart(text,0);range.setEnd(text,Math.min(1,text.length));firstTop=range.getBoundingClientRect().top;}
  const top=item.frame.getBoundingClientRect().top+firstTop;
  return rect.height>0&&top>=-1&&top<innerHeight*2;
 };
 const applyAutomatic=(pid,text)=>{
  if(!canWrite(pid)){deferred.set(pid,text);return;}
  deferred.delete(pid);callAll('trApply',pid,text,false);reflow();
 };
 const flushDeferred=()=>{for(const [pid,text] of deferred)if(canWrite(pid))applyAutomatic(pid,text);};
 const report=()=>{
  clearTimeout(reportTimer);
  reportTimer=null;
  if(!ready)return;
  const pagination=reader.pagination.state;
  const page=pagination.begin.absolutePageIndex;
  const total=pagination.numberOfTotalPages;
  if(Number.isInteger(page)&&page>=0&&page<total)bridge('onBookPage',(page+1)+'/'+total);
  const items=loaded().sort((a,b)=>a.index-b.index),height=innerHeight;
  if(paged){
   const edge=reader.pagination.state.begin;
   if(edge.spineItemIndex==null)return;
   activeIndex=edge.spineItemIndex;
   bridge('onActiveChapter',activeIndex);
   bridge('onScrollProgress',(edge.pageIndexInSpineItem||0)/Math.max(1,edge.numberOfPagesInSpineItem-1));
   flushDeferred();
   const item=items.find(x=>x.index===activeIndex);
   const pids=item?[...item.win.document.querySelectorAll('[data-pid],.tr-block[data-for]')]
    .filter(n=>visibleRect(item.frame,n)).map(n=>n.dataset.pid||n.dataset.for):[];
   bridge('onVisible',JSON.stringify([...new Set(pids)]));return;
  }
  const visible=items.filter(({frame})=>{const r=frame.getBoundingClientRect();return r.bottom>1&&r.top<height;});
  if(!visible.length)return;
  const nav=reader.navigation.getNavigation();
  const target=nav.type==='api'?nav.target:null;
  const requested=target?.type==='spineItem'?Number(target.value):target?.type==='selector'?Number(target.value.spineItem):null;
  const scroller=document.querySelector('[data-prose-reader-scroll-navigator]');
  const atEnd=scroller&&scroller.scrollTop>0&&scroller.scrollHeight-scroller.scrollTop-scroller.clientHeight<2;
  const last=visible.at(-1);
  const first=(atEnd&&last.index===boot.manifest.spineItems.length-1?last:null)||visible.find(x=>x.index===requested)||visible.find(x=>{const r=x.frame.getBoundingClientRect();return r.top<=height*.35&&r.bottom>height*.35;})||visible[0],r=first.frame.getBoundingClientRect();activeIndex=first.index;
  bridge('onActiveChapter',activeIndex);
  bridge('onScrollProgress',atEnd&&first.index===boot.manifest.spineItems.length-1?1:Math.max(0,Math.min(1,-r.top/Math.max(1,r.height-height))));
  if(scrolling){bridge('onVisible','[]');return;}
  flushDeferred();
  const pids=[];
  for(const {frame,win} of [...items].sort((a,b)=>(b.index===activeIndex)-(a.index===activeIndex)||a.index-b.index)){
   const frameRect=frame.getBoundingClientRect();
   if(frameRect.bottom<0||frameRect.top>height*2)continue;
   for(const node of win.document.querySelectorAll('[data-pid],.tr-block[data-for]')){
    const rect=node.getBoundingClientRect(),top=frameRect.top+rect.top,bottom=frameRect.top+rect.bottom;
    if(rect.height>0&&bottom>0&&top<height*2){const pid=node.dataset.pid||node.dataset.for;if(canWrite(pid)&&!pids.includes(pid))pids.push(pid);}
   }
  }
  bridge('onVisible',JSON.stringify(pids));
 };
 const schedule=()=>{if(!reportTimer)reportTimer=setTimeout(()=>{reportTimer=null;report();},120);};
 window.hasReaderSelection=()=>selectionIndex!==null;
 window.readerChildEvent=(index,name,arg,win)=>{
  if(name==='onReady'){
   if(paged)bindGestures(win);
   win.applyStyle(style);configureMode(win);
   for(const [pid,text] of Object.entries(translations))applyAutomatic(pid,text);
   if(notes.has(index))win.applyNotes(notes.get(index));
   schedule();return;
  }
  if(['onVisible','onScrollProgress','onActiveChapter','onChapterEnd','onChapterStart','onScrollRush'].includes(name))return;
  if(name==='onWordTap'){
   selectionIndex=index;
   const value=JSON.parse(arg),frame=frames().find(f=>f.contentWindow===win),r=frame?.getBoundingClientRect();
   if(r){value.x+=r.left;value.y+=r.top;}arg=JSON.stringify(value);
  }
  if(name==='onSelectionDismissed'){clear();}
  if(name==='onContentTap'){clear();}
  bridge(name,arg);
 };
 window.readerTurn=direction=>paged?(direction>0?reader.navigation.turnRight():reader.navigation.turnLeft()):direction>0?reader.navigation.turnBottom():reader.navigation.turnTop();
 window.trReceive=map=>{Object.assign(translations,map);for(const [pid,text] of Object.entries(map))applyAutomatic(pid,text);};
 window.trApply=(pid,text,error,show)=>{translations[pid]=text;if(show){deferred.delete(pid);callAll('trApply',pid,text,error,show);reflow();}else applyAutomatic(pid,text);};
 for(const name of ['trError','trLoading'])window[name]=(...args)=>{if(canWrite(args[0])){callAll(name,...args);reflow();}};
 // Clearing a placeholder must also reach loaded frames outside the viewport.
 window.trClear=pid=>{callAll('trClear',pid);reflow();};
 window.trSetMode=next=>{mode=next;loaded().forEach(({win})=>configureMode(win));reflow();schedule();};
 window.applyStyle=next=>{style={...style,...next};paintBackground(style.bg);callAll('applyStyle',style);reflow();};
 window.clearLive=clear;window.clearSelection=()=>callAll('clearSelection');
 window.setPageNumberVisible=()=>{};
 window.retainChapters=()=>{};
 window.appendChapter=()=>{};window.prependChapter=()=>{};
 window.reportWindow=report;
 window.reportCurrentPid=()=>{
  if(paged){bridge('onCurrentPid',window.readerPosition()?.pid||'');return;}
  const item=loaded().find(x=>x.index===activeIndex);if(!item)return;
  const fr=item.frame.getBoundingClientRect();
  const node=[...item.win.document.querySelectorAll('[data-pid]')].find(n=>n.getBoundingClientRect().bottom+fr.top>0);
  bridge('onCurrentPid',node?.dataset.pid||'');
 };
 window.reportSelection=()=>{const item=loaded().find(x=>x.index===(selectionIndex??activeIndex));item?.win.reportSelection();};
 window.applyNotes=(items,index=activeIndex)=>{notes.set(index,items);loaded().find(x=>x.index===index)?.win.applyNotes(items);};
 window.scrollToPid=(pid,offset=0)=>{const match=/^i(\d+):/.exec(pid);if(match)navigate(Number(match[1]),doc=>{
  const node=doc.querySelector('[data-pid="'+CSS.escape(pid)+'"]');
  if(!node)return undefined;
  const walker=doc.createTreeWalker(node,4);
  let left=offset,text;
  while((text=walker.nextNode())){
   if(left<text.length)return {node:text,offset:left};
   left-=text.length;
  }
  return {node};
 });};
 window.scrollToAnchor=id=>{
  navigate(activeIndex,doc=>{const node=doc.getElementById(id);return node?{node}:undefined;});
 };
 window.scrollToRatio=ratio=>{
  if(paged){
   const count=reader.pagination.state.begin.numberOfPagesInSpineItem||1;
   reader.navigation.goToPageOfSpineItem({spineItemId:String(activeIndex),pageIndex:Math.round(ratio*(count-1)),animation:false});return;
  }
  reader.navigation.navigate({target:ratioTarget(activeIndex,ratio),animation:false});
 };
 window.speakClear=()=>callAll('speakClear');
 window.speakMark=pid=>{callAll('speakClear');const item=findPid(pid);if(item)item.win.speakMark(pid);window.scrollToPid(pid);};
 // Chapter documents already carry the user's paper and ink colors.
 reader=createReader({theme:'publisher',manifest:boot.manifest,target:{type:'spineItem',value:boot.index},
  pageTurnMode:paged?'controlled':'scrollable',pageTurnDirection:paged&&!boot.verticalWriting?'horizontal':'vertical',numberOfAdjacentSpineItemToPreLoad:2,spreadMode:'never',pageTurnAnimation:boot.turnMode==='SLIDE'?'slide':'none'});
 window.readerEngine=reader;
 const bindGestures=paged?installPageGestures(reader,boot.turnMode,boot.manifest.spineItems.length,boot.manifest.readingDirection==='rtl',boot.verticalWriting):null;
 if(paged)bindGestures(window);else installContinuousLocation(reader);
 // Loading UI belongs to the app. Keep upstream copyright/license notices in
 // the packaged notices, not as branding on each chapter's placeholder.
 reader.hookManager.register('item.onBeforeContainerAttach',({element})=>{
  element.querySelector('.prose-reader-enhancer-loading-logo')?.remove();
  const details=element.querySelector('[data-details-element]');
  if(details)details.textContent=boot.loadingText||'正在加载…';
 });
 reader.spineItemsObserver.itemLoadStatusChange$.subscribe(({item})=>{
  const details=item.containerElement.querySelector('[data-details-element]');
  if(!details)return;
  details.hidden=!['loading','error'].includes(item.value.loadStatus);
  details.textContent=item.value.loadStatus==='error'?'章节加载失败，请返回后重试':boot.loadingText||'正在加载…';
 });
 reader.navigation.readingPosition$.subscribe(position=>{
  if(position.status==='error'){
   const el=document.getElementById('reader-error');el.textContent='章节加载失败，请返回后重试';el.hidden=false;
  }
  if(position.status==='success'){
   document.getElementById('reader-error').hidden=true;
   finishStartup();
   schedule();
  }
 });
 document.addEventListener('scroll',()=>{
  if(!ready)return;
  if(!scrolling){scrolling=true;bridge('onScrollRush');}
  clearTimeout(settleTimer);
  settleTimer=setTimeout(()=>{scrolling=false;report();},500);
  schedule();
 },true);
 // Short books leave space outside chapter frames. It must still open the
 // reading controls, and cancel a selection rather than trapping the user.
 document.addEventListener('click',()=>{
  if(window.hasReaderSelection()){clear();bridge('onSelectionDismissed');}
  else bridge('onContentTap');
 });
 reader.mount(document.getElementById('reader'));
 paintBackground(boot.background);
 setInterval(report,800);
}
