import {build} from 'esbuild';
import fs from 'node:fs';
const out='../../app/src/main/assets/text-editor';
fs.mkdirSync(out,{recursive:true});
await build({entryPoints:['editor.js'],bundle:true,minify:true,outfile:out+'/editor.js',target:'chrome100'});
fs.copyFileSync('index.html',out+'/index.html');
let notices='CodeMirror 6 and bundled dependencies. See native/text-editor/package-lock.json for pinned versions.\n\n';
function visit(dir){for(const name of fs.readdirSync(dir)){const p=dir+'/'+name;if(!fs.statSync(p).isDirectory())continue;if(name.startsWith('@')){visit(p);continue;}if(!fs.existsSync(p+'/package.json'))continue;const pkg=JSON.parse(fs.readFileSync(p+'/package.json'));if(pkg.name==='esbuild'||pkg.name.startsWith('@esbuild/'))continue;const license=fs.readdirSync(p).find(n=>/^license(-mit)?(\.txt|\.md)?$/i.test(n));if(!license)throw Error('Missing license: '+pkg.name);notices+=`${pkg.name} ${pkg.version}\n${fs.readFileSync(p+'/'+license,'utf8')}\n\n`;}}
visit('node_modules');fs.writeFileSync(out+'/LICENSES.txt',notices);
