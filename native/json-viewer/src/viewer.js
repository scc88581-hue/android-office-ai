/* Tree, folding and syntax highlighting are supplied by JSONEditor/Ace. */
const status=document.getElementById('status'),host=document.getElementById('editor');
const buttons=Object.fromEntries(['tree','code','validate','format','expand','collapse'].map(id=>[id,document.getElementById(id)]));
let editor,source='',valid=false,unsafeNumber=false,formatted=false;
function message(text,error=false){status.textContent=text;status.classList.toggle('error',error);}
function validate(){
 unsafeNumber=false;
 try{
  JSON.parse(source,(_,value)=>{if(typeof value==='number'&&(!Number.isFinite(value)||(Number.isInteger(value)&&!Number.isSafeInteger(value))))unsafeNumber=true;return value;});
  valid=true;
  message(unsafeNumber?'JSON 语法有效；包含超出安全精度的数字，仅显示完整源码，避免数值被取整。':'JSON 语法有效 · 只读查看');
 }catch(error){valid=false;message('JSON 语法错误\n'+error.message,true);}
 buttons.tree.disabled=!valid||unsafeNumber;
 return valid&&!unsafeNumber;
}
function show(mode){
 if(mode==='view'&&(!valid||unsafeNumber))return;
 editor?.destroy();
 editor=new JSONEditor(host,{mode,mainMenuBar:false,navigationBar:true,statusBar:true,
  language:'zh-CN',onEditable:()=>false,onError:error=>message(error.message,true),
  enableSort:false,enableTransform:false,colorPicker:false});
 // Always reload raw source. Never round-trip through JS numbers or write files.
 editor.setText(source);
 if(editor.aceEditor){editor.aceEditor.setFontSize(15);editor.aceEditor.setOption('wrap',true);}
 buttons.tree.setAttribute('aria-pressed',String(mode==='view'));
 buttons.code.setAttribute('aria-pressed',String(mode==='code'));
 buttons.expand.disabled=buttons.collapse.disabled=mode!=='view';
 buttons.expand.hidden=buttons.collapse.hidden=mode!=='view';
 buttons.format.hidden=mode!=='code';
 formatted=false;buttons.format.textContent='美化';buttons.format.disabled=!valid;
 window.jsonViewer=editor;
}
buttons.format.onclick=()=>{
 try{
  editor.setText(formatted?source:window.formatJsonSource(source));
  formatted=!formatted;buttons.format.textContent=formatted?'还原':'美化';
 }catch(error){message('无法美化：'+error.message,true);}
};
buttons.tree.onclick=()=>show('view');buttons.code.onclick=()=>show('code');
buttons.validate.onclick=()=>validate();buttons.expand.onclick=()=>editor.expandAll();buttons.collapse.onclick=()=>editor.collapseAll();
fetch('/document.json').then(response=>{if(!response.ok)throw Error('无法读取原始 JSON 文件');return response.text();}).then(text=>{
 source=text.replace(/^\uFEFF/,'');
 buttons.code.disabled=buttons.validate.disabled=false;
 show(validate()?'view':'code');
}).catch(error=>message(error.message,true));
