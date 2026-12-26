// Fixed synthetic generated examples only. This is a bounded DOM seam, not Chromium/WebView.
const fs=require('fs'),vm=require('vm');
let [,,infile,output]=process.argv;const fixture=JSON.parse(fs.readFileSync(infile,'utf8'));
if(JSON.stringify(fixture).length>100000 || fixture.scripts.some(s=>/\b(fetch|XMLHttpRequest|WebSocket|eval|Function|import|require|process|globalThis|window|parent|document\.cookie)\b/.test(s)))throw Error('refuse script outside fixture scope');
const context=vm.createContext(Object.create(null),{codeGeneration:{strings:false,wasm:false}});
const scaffold=`
const all=[];
class E {
 constructor(tag,attrs={},text='',children=[]){this.tagName=tag;this.attrs={...attrs};this.t=text;this.children=children;this.events={};this.classList={toggle:(c,on)=>{let a=(this.attrs.class||'').split(' ').filter(Boolean);if(on&&!a.includes(c))a.push(c);if(!on)a=a.filter(x=>x!==c);this.attrs.class=a.join(' ')}};this.style={setProperty:(k,v)=>{this.attrs['__style_'+k]=String(v)}};all.push(this);}
 get id(){return this.attrs.id||''} get value(){return this.attrs.value||''} set value(v){this.attrs.value=String(v)}
 get dataset(){let out={};for(const k in this.attrs)if(k.startsWith('data-'))out[k.slice(5)]=this.attrs[k];return out}
 get textContent(){return this.t+this.children.map(c=>c.textContent).join(' ')} set textContent(x){this.t=String(x);this.children=[]}
 setAttribute(k,v){this.attrs[k]=String(v)} getAttribute(k){return this.attrs[k]??null}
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
const document=Object.freeze({
 getElementById:id=>all.find(e=>e.id===id)||null,
 querySelectorAll:sel=>{if(sel.startsWith('.'))return all.filter(e=>(e.attrs.class||'').split(/\\s+/).includes(sel.slice(1)));throw Error('unsupported selector '+sel);},
 createElementNS:(ns,tag)=>new E(tag)
});
const snap=()=>({text:root.textContent, circles:all.filter(e=>e.tagName==='circle').map(e=>[e.id,e.attrs.r]),svg:all.filter(e=>e.tagName==='svg').map(e=>e.attrs),buttons:all.filter(e=>e.tagName==='button').map(e=>[e.id,e.attrs,e.textContent]),bars:all.filter(e=>e.tagName==='rect'&&e.attrs.class==='bar').map(e=>Number(e.attrs.height))});
`;
function run(s){return vm.runInContext(s,context,{timeout:1000})}
run('const FIXTURE='+JSON.stringify(fixture)+';'+scaffold);
fixture.scripts.forEach(run);
let result={initial:run('snap()'),checks:{},host_dom_seam_not_browser:true};
const contains=(v,n)=>v.includes(n.toFixed(2))||v.includes(n.toFixed(2).replace('.',','));
if(fixture.id==='V03'){
  for(let n of [3,5,8]){
    const post=run(`{let s=all.find(e=>e.tagName==='input'&&e.attrs.type==='range');s.value=${n};s.emit('input')}; snap()`);
    result['r'+n]=post;
    result.checks['numbers_r'+n]=contains(post.text,2*Math.PI*n)&&contains(post.text,Math.PI*n*n);
  }
  result.checks.geometry_changes=JSON.stringify(result.r3.circles)!==JSON.stringify(result.r8.circles);
}else{
  const post=run(`{let b=all.find(e=>e.tagName==='button'&&(/pct|percent/i.test(e.id)||/percent/i.test(e.attrs['data-mode']||'')||/процент|%/i.test(e.textContent)));if(!b)throw Error('no percent control');b.emit('click')};snap()`);
  result.percentage=post;
  result.checks.values=contains(post.text,16.67)&&contains(post.text,33.33)&&/50(?:[.,]00)?\s*%/.test(post.text);
  result.checks.text_changes=post.text!==result.initial.text;
}
result.pass=Object.values(result.checks).every(Boolean);
fs.writeFileSync(output,JSON.stringify(result,null,2));console.log(fixture.id,result.checks,result.pass);
