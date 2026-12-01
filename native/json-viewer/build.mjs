import {mkdir,copyFile,cp,readFile,writeFile,readdir} from 'node:fs/promises';
import {build} from 'esbuild';
const out='../../app/src/main/assets/json-viewer';
await mkdir(out,{recursive:true});
for(const name of ['jsoneditor.min.js','jsoneditor.min.css'])await copyFile('node_modules/jsoneditor/dist/'+name,out+'/'+name);
await cp('node_modules/jsoneditor/dist/img',out+'/img',{recursive:true});
for(const name of ['index.html','viewer.js','viewer.css'])await copyFile('src/'+name,out+'/'+name);
await build({entryPoints:['src/formatter.js'],bundle:true,minify:true,outfile:out+'/formatter.js',format:'iife',platform:'browser',target:'chrome100'});
const lock=JSON.parse(await readFile('package-lock.json','utf8'));
let notices='JSON viewer dependency licenses and notices\n\n';
for(const root of Object.keys(lock.packages).filter(p=>p.startsWith('node_modules/')&&!lock.packages[p].dev)){
 const pkg=JSON.parse(await readFile(root+'/package.json','utf8'));
 const files=(await readdir(root)).filter(n=>/^(licen[cs]e|copying|notice)([.\-]|$)/i.test(n));
 if(!files.length){
  const fallback={'@sphinxxxx/color-conversion':'color-conversion.txt','javascript-natural-sort':'natural-sort.txt'}[pkg.name];
  if(!fallback)throw Error('Missing license: '+root);
  notices+=`${pkg.name} ${pkg.version} (${pkg.license})\n`+await readFile('licenses/'+fallback,'utf8')+'\n';
  continue;
 }
 notices+=`${pkg.name} ${pkg.version} (${pkg.license})\n`;
 for(const name of files)notices+=await readFile(root+'/'+name,'utf8')+'\n';
 notices+='\n';
}
await writeFile('../../app/src/main/assets/licenses/json-viewer-notices.txt',notices);
