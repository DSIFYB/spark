// QA only: execute the synthetic generated circle interaction in a bounded DOM seam, not a browser.
// This is suitable ONLY for the fixed circle test, not arbitrary scripts or user inputs.
const fs=require('fs'),vm=require('vm');
if(process.argv.length!==3)process.exit(2);
const text=fs.readFileSync(process.argv[2],'utf8');if(text.length>20000)process.exit(2);
const m=text.match(/<script>([\s\S]*?)<\/script>/i);if(!m)throw Error('no generated script');
const ids=new Map();for(const id of ['r','c','l','o','s'])ids.set(id,{value:id==='r'?'3':'',textContent:'',attrs:Object.create(null),setAttribute(k,v){this.attrs[k]=String(v)}});
// Allow only this already inspected synthetic widget script. VM is a test seam, not production isolation.
const document=Object.freeze({getElementById(id){if(!ids.has(id))throw Error('bad id');return ids.get(id)}});
const context=vm.createContext({document}, {codeGeneration:{strings:false,wasm:false}});
vm.runInContext(m[1],context,{timeout:1000});
const initial=ids.get('c').attrs.r==='60'&&ids.get('s').textContent==='28.27';ids.get('r').value='1.5';
vm.runInContext('document.getElementById("r").oninput()',context,{timeout:1000});
const updated=ids.get('c').attrs.r==='30'&&ids.get('l').attrs.y2==='50'&&ids.get('s').textContent==='7.07'&&ids.get('o').textContent==='1.5';
console.log('generated_script_initial='+initial,'slider_event_updates_circle_and_area='+updated,'host_vm_not_browser=true');if(!initial||!updated)process.exit(1);
