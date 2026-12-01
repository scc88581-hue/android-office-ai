import {build} from 'esbuild';
import {mkdir,writeFile,readFile} from 'node:fs/promises';
const destination='../../app/src/main/assets/reader-engine';
await mkdir(destination,{recursive:true});
// Prose 40 constructs one nested Observable per spine item. On Android a book with
// thousands of chapters exhausts the call stack before its first chapter is laid out.
const sequentialSpineLayout = {
 name: 'sequential-spine-layout',
 setup(builder) {
  builder.onLoad({filter:/[\\/]@prose-reader[\\/]core[\\/]dist[\\/]index\.js$/}, async ({path}) => {
   const source = await readFile(path, 'utf8');
   const original = 'return this.spineItemsManager.items.slice(e.length).reduce((e, t) => e.pipe(v((e) => this.layOutItem(t, e[e.length - 1]?.endOffset ?? ba).pipe(O((t) => (e.push(t), e))))), b(() => A([...e])));';
   if (!source.includes(original)) throw new Error('Recheck sequential spine layout against the installed Prose version');
   const replacement = `if (this.spineItemsManager.items.length - e.length < 128) { ${original} }
   return b(() => {
     const laidOut = [...e];
     return layoutFrom(this.spineItemsManager.items.slice(e.length)).pipe(
       layoutConcatMap(item => this.layOutItem(item, laidOut.at(-1)?.endOffset ?? ba).pipe(
         layoutObserveOn(layoutQueue), layoutTap(result => laidOut.push(result))
       )), layoutIgnore(), layoutEnd(laidOut)
     );
   });`;
   const imports = 'import {from as layoutFrom, concatMap as layoutConcatMap, observeOn as layoutObserveOn, queueScheduler as layoutQueue, tap as layoutTap, ignoreElements as layoutIgnore, endWith as layoutEnd} from "rxjs";';
   return {contents: imports + '\n' + source.replace(original, replacement), loader:'js'};
  });
 }
};
await build({plugins:[sequentialSpineLayout],entryPoints:['src/engine.js'],bundle:true,format:'iife',target:'chrome110',minify:true,
 outfile:destination+'/prose.js',legalComments:'linked'});
const packages=['@prose-reader/core','@prose-reader/cfi','@prose-reader/shared','rxjs','tslib'];
let notices='Reader engine dependency notices\n\n';
for(const name of packages){
 const root='node_modules/'+name;
 const pkg=JSON.parse(await readFile(root+'/package.json','utf8'));
 let license='';
 for(const filename of ['LICENSE','LICENSE.txt','CopyrightNotice.txt']){
  try {license=await readFile(root+'/'+filename,'utf8');break;}catch{}
 }
 if(!license) throw Error('Missing license for '+name);
 notices+=`${name} ${pkg.version} (${pkg.license})\n${license}\n\n`;
}
await writeFile(destination+'/LICENSES.txt',notices);
await writeFile('../../app/src/main/assets/licenses/prose-reader-notices.txt',notices);
