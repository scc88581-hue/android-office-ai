import {SpineItemPosition} from '@prose-reader/core';

// Core 40.0.0's node locator still returns y=0 (its source marks vertical
// navigation TODO). Supply the missing continuous-flow coordinate through the
// exposed resolver. Prose still owns CFI anchors, restoration and navigation.
export function installContinuousLocation(reader) {
 const resolver=reader.navigation.navigationResolver.spineItemNavigator;
 const original=resolver.getNavigationFromNode;
 resolver.getNavigationFromNode=(item,node,offset)=>{
  if(item.item.renditionFlow!=='scrolled-continuous')return original(item,node,offset);
  const range=node.ownerDocument.createRange();
  if(node.nodeType===3){
   const start=Math.min(offset||0,node.length);
   range.setStart(node,start);range.setEnd(node,Math.min(start+1,node.length));
  }else range.selectNodeContents(node);
  const rect=[...range.getClientRects()].find(r=>r.height>0)||node.parentElement?.getBoundingClientRect();
  return rect?new SpineItemPosition({x:0,y:Math.max(0,rect.top)}):original(item,node,offset);
 };
}
