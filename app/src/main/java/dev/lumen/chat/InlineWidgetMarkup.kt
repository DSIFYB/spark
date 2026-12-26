package dev.lumen.chat

/**
 * A local presentation shell for generated HTML. The document is never interpolated into
 * the host DOM/scripts: it is escaped into an opaque-origin, scripts-only sandboxed iframe.
 * No generated code is run outside that frame. Keep the network barricades in InlineWidgets too.
 */
internal object InlineWidgetMarkup {
    const val MAX_HTML = 180_000
    private const val COMMON_POLICY = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; font-src data:; connect-src 'none'; form-action 'none'; object-src 'none'; base-uri 'none'; worker-src 'none'; media-src 'none'; manifest-src 'none';"
    private const val INNER_POLICY = COMMON_POLICY + " frame-src 'none'; child-src 'none';"
    private const val OUTER_POLICY = COMMON_POLICY + " frame-src about:;"
    private val DOCTYPE = Regex("(?is)^\\s*<!doctype[^>]*>")

    // Defensive backup for transport APIs that need not use the normal resource loader.
    // The iframe has no native bridge, same-origin storage, or permission to access Android.
    private const val HARDEN = """
(function(){
'use strict';
function lock(object,name,value) {
  try {
    Object.defineProperty(object,name,{value:value,configurable:false,writable:false});
  } catch(_) {}
}
for (const name of ['RTCPeerConnection','webkitRTCPeerConnection','mozRTCPeerConnection','RTCIceTransport','RTCDtlsTransport','RTCSctpTransport','WebTransport','WebSocket','EventSource','SharedWorker','Worker','BroadcastChannel','fetch','XMLHttpRequest','open']) {
  lock(window,name,undefined);
}
if ('navigator' in window) {
  lock(navigator,'sendBeacon',function(){return false;});
}
})();
"""
    // A one-way, numeric-only layout hint from the opaque iframe. The outer document
    // accepts no other message type and exposes no native bridge or privileged operation.
    // The host's CSP permits inline scripts because srcdoc inherits it; user HTML remains
    // escaped into sandbox srcdoc, so only this trusted static code runs in the host.
    private const val MEASURE_INNER = """
(function(){
'use strict';
let scheduled=false;
const diagramState=new WeakMap();
let pressedSvg=null;
function finiteBox(x,y,w,h){
  return [x,y,w,h,x+w,y+h].every(Number.isFinite)&&w>0&&h>0&&
    Math.max(Math.abs(x),Math.abs(y),Math.abs(x+w),Math.abs(y+h),w,h)<=1000000;
}
function attributeBox(svg){
  if(svg.hasAttribute('viewBox')){
    const v=svg.viewBox.baseVal;
    return finiteBox(v.x,v.y,v.width,v.height)?[v.x,v.y,v.width,v.height]:null;
  }
  const w=svg.clientWidth,h=svg.clientHeight;
  return finiteBox(0,0,w,h)?[0,0,w,h]:null;
}
function importantStyle(el,name,value){
  if(el.style.getPropertyValue(name)!==value||el.style.getPropertyPriority(name)!=='important')
    el.style.setProperty(name,value,'important');
}
// Fit only large, top-level finite SVG diagrams. Small symbols, nested SVGs,
// foreignObject and percentage geometry keep their authored coordinate system.
// Never resize a canvas or transform pointer coordinates. Fit changes viewBox,
// not DOM geometry, so the viewport clips overflow and does not cover controls.
// SVG units shrink with viewBox. Enlarge short numeric tick labels on small
// screens only when there is room. No changes to data, paths or coordinates.
function legibleTicks(svg,state,width){
  if(state.tickWidth===width)return;
  state.tickWidth=width;
  if(state.ticks){
    for(const t of state.ticks)if(t.el.style.fontSize===t.applied)t.el.style.removeProperty('font-size');
    state.ticks=null;
  }
  const texts=Array.from(svg.querySelectorAll('text'));
  if(texts.length<5||texts.length>48||svg.querySelector('animate,animateTransform,textPath'))return;
  const ticks=texts.filter(t=>!t.firstElementChild&&!t.style.fontSize&&
    /^[−+-]?\d{1,5}([.,]\d{1,3})?$/.test(t.textContent.trim()));
  if(ticks.length<5)return;
  const changes=[];
  for(const el of ticks){
    const ctm=el.getScreenCTM();
    if(!ctm)continue;
    const scale=Math.hypot(ctm.c,ctm.d);
    const size=parseFloat(getComputedStyle(el).fontSize);
    if(scale>0&&size>0&&size*scale<11){
      changes.push({el:el,applied:Math.min(size*1.65,11/scale).toFixed(2)+'px'});
    }
  }
  if(!changes.length)return;
  for(const t of changes){t.el.style.fontSize=t.applied;t.applied=t.el.style.fontSize;}
  const boxes=texts.map(t=>t.getBoundingClientRect());
  const overlap=boxes.some((a,i)=>boxes.slice(i+1).some(b=>
    a.left<b.right&&b.left<a.right&&a.top<b.bottom&&b.top<a.bottom));
  if(overlap){
    for(const t of changes)t.el.style.removeProperty('font-size');
  }else state.ticks=changes;
}
function fitDiagrams(){
  const diagrams=document.querySelectorAll('svg');
  for(let i=0;i<Math.min(diagrams.length,24);i++){
    const svg=diagrams[i];
    if(svg.ownerSVGElement)continue;
    const rect=svg.getBoundingClientRect();
    if(rect.width<120||rect.height<80)continue;
    importantStyle(svg,'overflow','hidden');
    importantStyle(svg,'max-width','100%');
    if(pressedSvg===svg||svg.querySelector('svg,foreignObject')||
      svg.getElementsByTagName('*').length>384||
      svg.querySelector('[x$="%"],[y$="%"],[cx$="%"],[cy$="%"],[r$="%"],[rx$="%"],[ry$="%"],[width$="%"],[height$="%"]'))continue;
    const current=svg.getAttribute('viewBox');
    let state=diagramState.get(svg);
    // If authored JS changes viewBox, treat that as a new baseline, not a stale app fit.
    if(!state||current!==state.applied){
      const base=attributeBox(svg);
      if(!base)continue;
      state={base:base,author:current,applied:current,aspect:svg.getAttribute('preserveAspectRatio'),forcedAspect:false};
      diagramState.set(svg,state);
    }
    legibleTicks(svg,state,Math.round(rect.width));
    let box;
    try{box=svg.getBBox();}catch(_){continue;}
    if(!finiteBox(box.x,box.y,box.width,box.height))continue;
    const [x,y,w,h]=state.base;
    const pad=Math.max(2,Math.min(28,Math.max(w,h)*0.035));
    // Keep authored whitespace/axes and only extend when geometry exceeds the
    // authored bounds. A little padding includes strokes/labels at the edge.
    const left=Math.min(x,box.x-pad),top=Math.min(y,box.y-pad);
    const right=Math.max(x+w,box.x+box.width+pad),bottom=Math.max(y+h,box.y+box.height+pad);
    const fw=right-left,fh=bottom-top;
    if(!finiteBox(left,top,fw,fh)||fw>w*8||fh>h*8)continue;
    const expanded=left<x-0.5||top<y-0.5||right>x+w+0.5||bottom>y+h+0.5;
    let desired=state.author;
    if(expanded)desired=[left,top,fw,fh].map(v=>Math.round(v*1000)/1000).join(' ');
    if(current!==desired){
      if(desired===null)svg.removeAttribute('viewBox');else svg.setAttribute('viewBox',desired);
      state.applied=desired;
    }
    // A fitted diagram must not be stretched/cropped by preserveAspectRatio=none/slice.
    // Restore the authored setting when the dynamic geometry fits its original box.
    const aspect=svg.getAttribute('preserveAspectRatio');
    if(expanded&&aspect!==null&&/(?:^|\s)(?:none|slice)(?:\s|$)/.test(aspect)){
      svg.setAttribute('preserveAspectRatio','xMidYMid meet');state.forcedAspect=true;
    }else if(!expanded&&state.forcedAspect){
      if(aspect==='xMidYMid meet'){
        if(state.aspect===null)svg.removeAttribute('preserveAspectRatio');else svg.setAttribute('preserveAspectRatio',state.aspect);
      }
      state.forcedAspect=false;
    }
  }
  // Generated control rows can otherwise have a non-wrapping fixed flex layout.
  // Limit changes to ancestors immediately containing actual controls.
  const controls=document.querySelectorAll('input:not([type=hidden]),textarea,button,select');
  for(let i=0;i<Math.min(controls.length,64);i++){
    const parent=controls[i].parentElement;
    if(!parent)continue;
    const style=getComputedStyle(parent);
    if(style.display==='flex'||style.display==='inline-flex'){
      importantStyle(parent,'min-width','0');
      importantStyle(parent,'max-width','100%');
      if(style.flexWrap==='nowrap')importantStyle(parent,'flex-wrap','wrap');
    }
  }
}
function report(){
  scheduled=false;
  const b=document.body;
  if(!b)return;
  fitDiagrams();
  const rect=b.getBoundingClientRect();
  const sy=window.scrollY||0;
  let height=rect.bottom+sy+Math.max(0,parseFloat(getComputedStyle(b).marginBottom)||0);
  // documentElement.scrollHeight is at least the viewport, even for tiny widgets.
  // Use real body/child bounds; consider the document scroll extent only for overflow.
  const children=b.children;
  for(let i=0;i<Math.min(children.length,256);i++){
    const child=children[i];
    const cr=child.getBoundingClientRect();
    if(cr.height>0)height=Math.max(height,cr.bottom+sy+Math.max(0,parseFloat(getComputedStyle(child).marginBottom)||0));
  }
  const docHeight=document.documentElement.scrollHeight;
  if(docHeight>window.innerHeight+1)height=Math.max(height,docHeight);
  if(Number.isFinite(height)&&height>0)parent.postMessage(Math.min(16384,Math.ceil(height)),'*');
}
function defer(){
  if(!scheduled){scheduled=true;setTimeout(report,80);}
}
document.addEventListener('DOMContentLoaded',function(){
  defer();
  if(typeof ResizeObserver==='function'){
    const observer=new ResizeObserver(defer);observer.observe(document.body);
  }
  if(typeof MutationObserver==='function')new MutationObserver(defer).observe(document.body,{subtree:true,childList:true,attributes:true,characterData:true});
  if(document.fonts&&document.fonts.ready)document.fonts.ready.then(defer);
});
document.addEventListener('input',defer,true);
document.addEventListener('change',defer,true);
document.addEventListener('pointerdown',function(event){
  const node=event.target;
  pressedSvg=node&&typeof node.closest==='function'?node.closest('svg'):null;
},true);
function releasePointer(){pressedSvg=null;defer();}
document.addEventListener('pointerup',releasePointer,true);
document.addEventListener('pointercancel',releasePointer,true);
window.addEventListener('load',defer);
window.addEventListener('resize',defer);
})();
"""
    private const val MEASURE_OUTER = """
(function(){
'use strict';
window.__lumenWidgetHeight=0;
window.addEventListener('message',function(event){
  const widget=document.getElementById('lumen-widget');
  if(!widget||event.source!==widget.contentWindow||event.origin!=='null')return;
  const n=event.data;
  if(typeof n==='number'&&Number.isFinite(n)&&n>0)
    window.__lumenWidgetHeight=Math.min(16384,Math.ceil(n));
});
})();
"""
    fun supported(html: String): Boolean = html.isNotBlank() && html.length <= MAX_HTML

    private fun attr(value: String): String = buildString(value.length) {
        for (c in value) append(when(c) {
            '&' -> "&amp;"
            '<' -> "&lt;"
            '>' -> "&gt;"
            '"' -> "&quot;"
            '\'' -> "&#39;"
            '\u0000' -> "\ufffd"
            else -> c
        })
    }

    /** Separate well-formed shell for both pages; CSP accumulates and cannot be loosened by HTML. */
    fun page(html: String, dark: Boolean, sparkDefaults:Boolean=true): String {
        require(supported(html))
        val fg = if(sparkDefaults)"var(--spark-ink)" else if(dark)"#F2F2F1" else "#191919"
        val mode = if (dark) "dark" else "light"
        val inner = buildString {
            append("<!doctype html><meta charset=\"utf-8\">")
            append("<meta http-equiv=\"Content-Security-Policy\" content=\"")
            append(INNER_POLICY).append("\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            append("<meta name=\"referrer\" content=\"no-referrer\">")
            append("<style>${if(sparkDefaults)SparkGeneratedVisuals.css(dark) else ""}html{color-scheme:$mode;-webkit-text-size-adjust:100%;}html,body{background:transparent;color:$fg;}body{margin:0;font-family:system-ui,sans-serif;}img,svg,canvas{max-width:100%;}svg:not(svg svg){overflow:hidden!important;max-width:100%!important;}input:not([type=hidden]),textarea,button,select{max-width:100%!important;min-width:0!important;}label,output,button{overflow-wrap:anywhere;}button{white-space:normal;}input[type=range]{touch-action:pan-y;accent-color:$fg;}*{box-sizing:border-box;} :where(button,select,input,textarea){font:inherit;} :where(button,select,input[type=button],input[type=submit]){min-height:48px;} :where(input[type=range]){min-height:48px;margin-inline:0;} :where(pre){overflow-x:auto;max-width:100%;} :where(button,input,select,textarea):focus-visible{outline:2px solid currentColor;outline-offset:2px;} @media(prefers-reduced-motion:reduce){*,*::before,*::after{animation-duration:0.01ms!important;transition-duration:0.01ms!important;scroll-behavior:auto!important;}}</style>")
            append("<script>").append(HARDEN).append(MEASURE_INNER).append("</script>")
            append(DOCTYPE.replaceFirst(html, ""))
        }
        // srcdoc's origin remains unique thanks to the absence of allow-same-origin.
        // The only host listener accepts a bounded numeric layout hint; no native bridge.
        return """<!doctype html><html lang="ru"><head>
<meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="no-referrer">
<meta http-equiv="Content-Security-Policy" content="$OUTER_POLICY">
<style>html,body{width:100%;height:100%;overflow:hidden;margin:0;padding:0;background:transparent;color-scheme:$mode;}iframe{display:block;width:100%;height:100%;border:0;background:transparent;color-scheme:$mode;}</style>
<script>$MEASURE_OUTER</script>
</head><body><iframe id="lumen-widget" title="Интерактивный ответ" sandbox="allow-scripts" referrerpolicy="no-referrer" srcdoc="${attr(inner)}"></iframe></body></html>"""
    }
}
