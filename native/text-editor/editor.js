import MarkdownIt from 'markdown-it';
const renderer=new MarkdownIt({html:false,linkify:false});
import {basicSetup} from 'codemirror';
import {EditorView} from '@codemirror/view';
import {EditorState,Compartment} from '@codemirror/state';
import {markdown} from '@codemirror/lang-markdown';
import {undo,redo} from '@codemirror/commands';
import {openSearchPanel} from '@codemirror/search';
const send=data=>window.TextEditorNative?.postMessage(JSON.stringify(data));
const editable=new Compartment();let editor;let initial=[];
window.textEditor={
 loadPart(text){initial.push(text);},
 loadComplete(isMarkdown){this.load(initial.join(''),isMarkdown);initial=[];},
 load(text,isMarkdown){if(editor)return;editor=new EditorView({parent:document.querySelector('#editor'),state:EditorState.create({doc:text,extensions:[basicSetup,EditorView.lineWrapping,isMarkdown?markdown():[],editable.of(EditorView.editable.of(true)),EditorView.updateListener.of(u=>{if(u.docChanged)send({type:'dirty'});})]})});send({type:'ready'});},
 preview(show){if(!editor)return;const panel=document.querySelector('#preview');if(show){panel.innerHTML=renderer.render(editor.state.doc.toString());editor.contentDOM.blur();}panel.hidden=!show;document.querySelector('#editor').hidden=show;if(!show)editor.requestMeasure();},
 action(action){if(!editor)return;if(action==='undo')undo(editor);if(action==='redo')redo(editor);if(action==='search')openSearchPanel(editor);},
 enable(value){if(editor)editor.dispatch({effects:editable.reconfigure(EditorView.editable.of(value))});},
 export(){if(!editor)return;const text=editor.state.doc.toString();for(let offset=0;offset<Math.max(1,text.length);offset+=32768)send({type:'text',offset,end:offset+32768>=text.length,text:text.slice(offset,offset+32768)});}
};
send({type:'boot'});
