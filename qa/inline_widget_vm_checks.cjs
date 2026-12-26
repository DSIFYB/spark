// Runs the exact trusted Kotlin-emitted host scripts, with synthetic DOM geometry.
// It is not a browser layout, Android lifecycle, touch, or sandbox enforcement test.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const [formPath, quotePath, nativePath] = process.argv.slice(2);
const html = fs.readFileSync(formPath, 'utf8');
const scripts = value => Array.from(value.matchAll(/<script>([\s\S]*?)<\/script>/g), m => m[1]);
const decode = value => value.replace(/&(amp|quot|lt|gt|#39);/g, (entity, name) => ({amp:'&',quot:'"',lt:'<',gt:'>','#39':"'"})[name]);
const source = value => decode(value.match(/\bsrcdoc="([^"]*)"/)[1]);
const inner = source(html);
assert.match(html, /sandbox="allow-scripts"/);
assert.doesNotMatch(html, /allow-same-origin|allow-forms|allow-top-navigation/);
assert.match(inner, /connect-src 'none'; form-action 'none';/);
// Default browser inline margins make authored width:100% spill on compact layouts.
assert.match(inner, /:where\(input\[type=range\]\)\{min-height:48px;margin-inline:0;/);
assert.match(inner, /input:not\(\[type=hidden\]\),textarea,button,select\{max-width:100%!important;min-width:0!important/);
const quoted = source(fs.readFileSync(quotePath, 'utf8'));
assert.match(quoted, /Hello &amp; &lt;script&gt; "onload"/);

// The outer shell consumes only positive finite numeric messages from its own opaque iframe.
let message;
const child = {};
const win = {addEventListener: (type, callback) => {if (type === 'message') message = callback;}};
vm.runInNewContext(scripts(html)[0], {window:win, document:{getElementById: () => ({contentWindow:child})}});
for (const event of [
  {source:{},origin:'null',data:100}, {source:child,origin:'https://example.invalid',data:100},
  {source:child,origin:'null',data:'100'}, {source:child,origin:'null',data:Infinity},
  {source:child,origin:'null',data:0}, {source:child,origin:'null',data:-1}
]) {
  message(event);
  assert.equal(win.__lumenWidgetHeight, 0);
}
message({source:child,origin:'null',data:232.4});
assert.equal(win.__lumenWidgetHeight, 233);
message({source:child,origin:'null',data:1e9});
assert.equal(win.__lumenWidgetHeight, 16384);
console.log('PASS exact outer JavaScript: iframe identity, opaque origin, finite number, clamp, escaped HTML');

// Geometry fixtures run the actual measurement and control-wrap code (not a regex substitute).
const properties = new Map();
const flex = {style:{getPropertyValue:n=>properties.get(n)?.[0],getPropertyPriority:n=>properties.get(n)?.[1],setProperty:(n,v,p)=>properties.set(n,[v,p])}};
const fields = [ {parentElement:flex}, {parentElement:flex} ];
let styleMode = 'flex';
let bottom = 252;
const viewBounds = {width:320,height:390};
const body = {getBoundingClientRect:()=>({bottom}),children: []};
const innerEvents = {};
const windowEvents = {};
const reports = [];
const timers = [];
const attrs = new Map([['viewBox','0 0 300 220'],['preserveAspectRatio','none']]);
const svgProperties = new Map();
let bbox = {x:100,y:12,width:70,height:70};
const svg = {
  ownerSVGElement:null,clientWidth:300,clientHeight:220,
  getBoundingClientRect:()=>({width:300,height:220}),getBBox:()=>bbox,querySelector:()=>null,
  getElementsByTagName:()=>[1,2],getAttribute:n=>attrs.get(n)??null,hasAttribute:n=>attrs.has(n),
  setAttribute:(n,v)=>attrs.set(n,v),removeAttribute:n=>attrs.delete(n),
  viewBox:{get baseVal(){const [x,y,width,height]=attrs.get('viewBox').split(' ').map(Number);return{x,y,width,height};}},
  style:{getPropertyValue:n=>svgProperties.get(n)?.[0],getPropertyPriority:n=>svgProperties.get(n)?.[1],setProperty:(n,v,p)=>svgProperties.set(n,[v,p])}
};
const document = {
  body,documentElement:{scrollHeight:390},
  addEventListener:(type,callback)=>{innerEvents[type]=callback;},
  querySelectorAll: selector => {
    if (selector === 'svg') return [svg];
    assert.equal(selector, 'input:not([type=hidden]),textarea,button,select');
    return fields;
  }
};
const context = {
  document,window:{scrollY:0,innerHeight:viewBounds.height,addEventListener:(type,cb)=>windowEvents[type]=cb},
  getComputedStyle:node=>node===flex?{display:styleMode,flexWrap:'nowrap'}:{marginBottom:'0'},
  parent:{postMessage:(height,target)=>{assert.equal(target,'*');reports.push(height);}},
  setTimeout:cb=>timers.push(cb)
};
vm.runInNewContext(scripts(inner)[0],context);
const tick = () => {assert.equal(timers.length,1);timers.shift()();};
innerEvents.DOMContentLoaded();
windowEvents.load(); // multiple notifications coalesce
tick();
assert.equal(reports.at(-1),252);
assert.equal(attrs.get('viewBox'),'0 0 300 220');
for (const [k,v] of [['min-width','0'],['max-width','100%'],['flex-wrap','wrap']])
  assert.deepEqual(properties.get(k),[v,'important']);
assert.deepEqual(svgProperties.get('overflow'),['hidden','important']);
bbox={x:-42,y:-35,width:410,height:270};
bottom=660;
innerEvents.input();tick();
assert.equal(reports.at(-1),660);
const [x,y,w,h]=attrs.get('viewBox').split(' ').map(Number);
assert.ok(x<=bbox.x&&y<=bbox.y&&x+w>=bbox.x+bbox.width&&y+h>=bbox.y+bbox.height);
assert.equal(attrs.get('preserveAspectRatio'),'xMidYMid meet');
bbox={x:100,y:12,width:70,height:70};
innerEvents.change();tick();
assert.equal(attrs.get('viewBox'),'0 0 300 220');
assert.equal(attrs.get('preserveAspectRatio'),'none');
styleMode='block';properties.clear();
windowEvents.resize();tick();
assert.equal(properties.size,0);
document.documentElement.scrollHeight=20000;
windowEvents.resize();tick();
assert.equal(reports.at(-1),16384);
console.log('PASS exact inner JavaScript: bounded intrinsic resize, visible form flex wrap, large geometry fit and reset');

const native=fs.readFileSync(nativePath,'utf8');
assert.match(native,/previous!=null&&previous!=version\)\{\s*release\(key,false\);failed\.remove\(key\);measuredHeights\.remove\(key\)/);
assert.match(native,/setOnClickListener\s*\{\s*if\(paused\|\|slots\[slot\.key\]!==slot\|\|!slot\.host\.isAttachedToWindow\)return@setOnClickListener/);
assert.match(native,/refreshed\.paused\|\|paused\|\|!view\.isAttachedToWindow\)return@evaluateJavascript/);
assert.match(native,/missedHeights>=12/);
assert.match(native,/scroll\.scrollY-oldY\)<=px\(3\)/);
assert.match(native,/wrapFallback\(slot\.host,FALLBACK_MIN_DP\)/);
assert.match(native,/minHeight=px\(48\);minimumHeight=px\(48\)/);
assert.match(native,/slot\.key in failed \|\| !slot\.host\.isAttachedToWindow/);
for(const flag of ['blockNetworkLoads = true','allowFileAccess = false','allowContentAccess = false','domStorageEnabled = false'])
  assert.ok(native.includes(flag),flag);
assert.doesNotMatch(native,/addJavascriptInterface\(/);
console.log('PASS Android source gates: edited content invalidates stale failed view; tap-only retry, lifecycle probe bound, scroll ownership, accessible wrapping, isolation');
