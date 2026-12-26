// v2: Same fixed benchmark, isolate harness lexical names from authored scripts. NOT browser.
const fs=require('fs'),vm=require('vm');
const fixture=JSON.parse(fs.readFileSync(process.argv[2],'utf8'));
if(JSON.stringify(fixture).length>200000 || fixture.scripts.some(s=>/\b(fetch|XMLHttpRequest|WebSocket|eval|Function|import|require|process|globalThis|window|parent|document\.cookie|constructor|__proto__)\b/.test(s)))throw Error('refuse script outside fixture scope');
const context=vm.createContext(Object.create(null),{codeGeneration:{strings:false,wasm:false}});
const scaffold=`
const all=[];
class E {
 constructor(tag,attrs={},text='',children=[]){this.tagName=tag;this.attrs={...attrs};this.t=text;this.children=children;this.events={};this.classList={toggle:(c,on)=>{let a=(this.attrs.class||'').split(' ').filter(Boolean);if(on&&!a.includes(c))a.push(c);if(!on)a=a.filter(x=>x!==c);this.attrs.class=a.join(' ')}};this.style={setProperty:(k,v)=>{this.attrs['__style_'+k]=String(v)}};all.push(this);}
 get id(){return this.attrs.id||''} get min(){return this.attrs.min||''} get max(){return this.attrs.max||''} get valueAsNumber(){return Number(this.value)} get value(){return this.attrs.value||''} set value(v){this.attrs.value=String(v)}
 get dataset(){let out={};for(const k in this.attrs)if(k.startsWith('data-'))out[k.slice(5)]=this.attrs[k];return out}
 get textContent(){return this.t+this.children.map(c=>c.textContent).join(' ')} set textContent(x){this.t=String(x);this.children=[]}
 setAttribute(k,v){this.attrs[k.toLowerCase()]=String(v)} getAttribute(k){return this.attrs[k.toLowerCase()]??null}
 querySelectorAll(sel){
  const descend=n=>n.children.flatMap(c=>[c,...descend(c)]);
  const nodes=descend(this);
  if(sel==='button[data-mode]')return nodes.filter(e=>e.tagName==='button'&&e.attrs['data-mode']!==undefined);
  if(sel.startsWith('#'))return nodes.filter(e=>e.id===sel.slice(1));
  if(['[data-value="a"]','[data-value="b"]','[data-value="c"]'].includes(sel))return nodes.filter(e=>e.attrs['data-value']===sel[13]);
  throw Error('unsupported element selector '+sel);
 }
 querySelector(sel){return this.querySelectorAll(sel)[0]||null;}
 appendChild(n){this.children.push(n);return n} addEventListener(k,f){(this.events[k]??=[]).push(f)}
 emit(k){for(let f of this.events[k]||[])f.call(this,{target:this});if(typeof this['on'+k]==='function')this['on'+k]({target:this})}
}
const build=(n)=>new E(n.tag,n.attrs,n.text,n.children.map(build));
const root=build(FIXTURE.tree);
const doc=Object.freeze({
 addEventListener:(name,fn)=>{if(name==='DOMContentLoaded')fn();else throw Error('unsupported document event '+name);},
 querySelector:sel=>{if(sel.startsWith('#'))return all.find(e=>e.id===sel.slice(1))||null;if(/^\\.[A-Za-z_][A-Za-z0-9_-]*$/.test(sel))return all.find(e=>(e.attrs.class||'').split(/\\s+/).includes(sel.slice(1)))||null;if(sel==='input[type=range]')return all.find(e=>e.tagName==='input'&&e.attrs.type==='range')||null;return all.find(e=>e.tagName===sel)||null;},
 getElementById:id=>all.find(e=>e.id===id)||null,
 querySelectorAll:sel=>{if(sel.startsWith('.'))return all.filter(e=>(e.attrs.class||'').split(/\\s+/).includes(sel.slice(1)));throw Error('unsupported selector '+sel);},
 createElementNS:(ns,tag)=>new E(tag)
});
const snap=()=>{const copy=e=>({tag:e.tagName,attrs:e.attrs,text:e.textContent,children:e.children.map(copy)});return copy(root)};
const slider=()=>all.find(e=>e.tagName==='input'&&e.attrs.type==='range');
// Only the intended browser-like document object is global. All other bindings
// stay inside this lexical closure, so ordinary top-level model code may declare
// const slider, root, all, snap, etc. without false SyntaxError.
Object.defineProperty(globalThis,'document',{value:doc,configurable:false,writable:false});
return Object.freeze({snap,range:()=>slider()?.attrs,step:r=>{let s=slider();s.value=r;s.emit('input');s.emit('change');return snap()}});
`;
const namespace='__sparkGateVisualHarnessV2__';
if(fixture.scripts.some(s=>s.includes(namespace)))throw Error('reserved fixture namespace');
function run(s){return vm.runInContext(s,context,{timeout:1000})}
run('const '+namespace+'=(()=>{const FIXTURE='+JSON.stringify(fixture)+';'+scaffold+'})();');
fixture.scripts.forEach(run);
const snapCopy=code=>JSON.parse(run('JSON.stringify('+code+')'));
const result={initial:snapCopy(namespace+'.snap()'),slider:snapCopy(namespace+'.range()')};
if(!result.slider)throw Error('Missing range input');
for(const r of [3,5,8])result['r'+r]=snapCopy(namespace+'.step('+r+')');
fs.writeFileSync(process.argv[3],JSON.stringify(result));
