package dev.lumen.chat
import java.io.File
fun main(args:Array<String>){
  val normal = """<!doctype html><html lang="ru"><head><meta charset="utf-8"><style>body{display:grid;place-items:center;gap:8px}svg{width:230px;height:230px}input{width:85%}</style></head><body><svg viewBox="0 0 220 220"><circle id="circle" cx="110" cy="110" r="50" fill="#386358"/></svg><label for="radius">Радиус: <output id="result">50</output></label><input id="radius" type="range" min="10" max="90" value="50"><script>const slider=document.querySelector('#radius'); slider.oninput=()=>{document.querySelector('#circle').setAttribute('r',slider.value); document.querySelector('#result').textContent=slider.value;};</script></body></html>"""
  val attack = """<html><body><output id="results"></output><script>
    const out=document.querySelector('#results'); const add=(name,value)=>out.textContent+=name+'='+value+';';
    try {add('parent',!!parent.document)} catch(e){add('parent','blocked')}
    try {add('storage',!!localStorage)} catch(e){add('storage','blocked')}
    add('rtc',typeof RTCPeerConnection); add('xhr',typeof XMLHttpRequest);add('fetch',typeof fetch);add('open',typeof open); 
    const f=document.createElement('iframe');document.body.appendChild(f);
    try {add('nested',typeof f.contentWindow.RTCPeerConnection)}catch(e){add('nested','blocked')}
    try{const x=document.createElement('img');x.src='https://invalid.example/probe';document.body.appendChild(x)}catch(e){add('img','blocked')}
    try{const a=document.createElement('a');a.href='https://invalid.example/probe';a.target='_top';document.body.appendChild(a);a.click()}catch(e){add('nav','blocked')}
  </script></body></html>"""
  val overlap = """<!doctype html><html><head><style>
    body{padding:8px}.controls{display:flex;flex-wrap:nowrap;gap:8px;align-items:center}
    #leg{width:205px;flex-shrink:0}#reset{width:155px;flex-shrink:0;height:44px}
    #diagram{display:block;width:300px;height:220px;overflow:visible!important}
    #icon{width:24px;height:24px;overflow:visible}
  </style></head><body><svg id="icon" viewBox="0 0 24 24"><circle cx="12" cy="12" r="13"/></svg>
  <div class="controls"><input id="leg" type="range" min="0" max="100" value="0"><button id="reset">Reset</button></div>
  <svg id="diagram" viewBox="0 0 300 220" preserveAspectRatio="none">
    <path d="M100 150 L190 150 L100 70 Z" fill="#809cc8"/>
    <rect id="square" x="100" y="12" width="70" height="70" fill="#ed7149"/>
  </svg><output id="actual">0</output><script>
    const slider=document.querySelector('#leg'),sq=document.querySelector('#square'),output=document.querySelector('#actual');
    function update(){const n=Number(slider.value);sq.setAttribute('x',100-n*1.6);sq.setAttribute('y',12-n*1.7);
      sq.setAttribute('width',70+n*1.25);sq.setAttribute('height',70+n*1.25);output.textContent=n;}
    slider.addEventListener('input',update);document.querySelector('#reset').onclick=()=>{slider.value=0;update();};
  </script></body></html>"""
  val quoted = """<html><body><span id="s">Hello &amp; &lt;script&gt; "onload"</span><div>&quot;</div></body></html>"""
  check(InlineWidgetMarkup.supported(normal))
  check(!InlineWidgetMarkup.supported(" "))
  check(!InlineWidgetMarkup.supported("a".repeat(InlineWidgetMarkup.MAX_HTML+1)))
  val output=File(args[0]); output.mkdirs()
  for((n,h) in listOf("radius" to normal, "attack" to attack, "quotes" to quoted, "overlap" to overlap)){
    val doc=InlineWidgetMarkup.page(h,false)
    check(doc.contains("sandbox=\"allow-scripts\""))
    check(!doc.contains("allow-same-origin"))
    check(!doc.contains(h))
    output.resolve(n+".html").writeText(doc)
  }
  output.resolve("dark.html").writeText(InlineWidgetMarkup.page(normal,true))
  println("PASS widget page markup: bounds, opaque sandbox, escaped model document")
}
