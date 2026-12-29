"""Membuat Nexus Craft versi mandiri dari bagian game di aplikasi utama."""
import re, pathlib
root = pathlib.Path(__file__).resolve().parent.parent
src = (root / 'app/src/main/assets/index.html').read_text()
css = '\n'.join(l for l in src.splitlines() if l.startswith(('#g3{', '.wrap3{', '#hot{', '#hot button.on')))
a = src.index('<section id="g3"'); section = src[a:src.index('</section>', a) + 10]
a = src.index('/* Nexus Craft: dunia balok'); code = src[a:src.index('})();', src.index('window.__c=', a)) + 5]
def sub(text, old, new):
    assert old in text, old
    return text.replace(old, new, 1)
code = sub(code, "$('#craft').onclick=open;", "")
code = sub(code, "$('#back3').onclick=()=>{move=look=null;save();show('dash')};",
           "document.addEventListener('visibilitychange',()=>{if(document.hidden&&P)save()});")
code = sub(code, "window.__c=", "open();window.__c=")
section = sub(section, '<button id="back3">← Kembali</button>', '')
page = f'''<!doctype html>
<html lang="id"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<title>Nexus Craft</title>
<style>
*{{box-sizing:border-box;margin:0;padding:0;user-select:none;-webkit-tap-highlight-color:transparent}}
body{{background:#030813;color:#cdf6ff;font-family:system-ui,sans-serif}}
button{{font:inherit;color:#cdf6ff;background:#0e4560;border:1px solid #2ab9d8;border-radius:12px;padding:12px 16px}}
.screen{{display:flex;flex-direction:column;align-items:center;min-height:100vh}}
.row{{display:flex;gap:8px;margin:8px}}
{css}
/* tampilan mendatar: game memenuhi layar, tombol di atasnya */
html,body{{height:100%;overflow:hidden;touch-action:none}}
#g3{{position:fixed;inset:0;padding:0;min-height:0}}
.wrap3{{position:absolute;inset:0;max-width:none}}
#cv3{{width:100%;height:100%;max-width:none;border-radius:0}}
#g3 button{{background:rgba(8,20,34,.55);border-color:rgba(255,255,255,.45);color:#fff}}
#g3 .row{{position:absolute;margin:0;z-index:2}}
#g3 .row:has(#mode3){{top:8px;right:12px}}
#g3 .row:has(#c1){{top:8px;left:12px}}
#g3 .row:has(#mode3) button,#g3 .row:has(#c1) button{{padding:6px 10px;font-size:12px}}
#g3 .row:has(#jump3){{display:block;right:0;bottom:0;width:0;height:0}}
#mine3,#put3,#jump3{{position:fixed;width:68px;height:68px;border-radius:50%;padding:0;font-size:11px;touch-action:none;z-index:2}}
#jump3{{right:18px;bottom:24px}}#mine3{{right:98px;bottom:62px}}#put3{{right:22px;bottom:104px}}
#hot{{position:absolute;bottom:6px;left:50%;translate:-50% 0;margin:0;grid-template-rows:auto;width:min(46vw,480px);z-index:2;background:rgba(0,0,0,.35);border-radius:8px;padding:3px;touch-action:pan-x}}
#hot button{{touch-action:pan-x}}#g3 #hot button.on{{background:#ffd166}}
#info3{{position:absolute;bottom:62px;left:0;right:0;text-align:center;color:#fff;text-shadow:0 1px 3px #000;pointer-events:none;z-index:2}}
#joy{{position:absolute;left:44px;bottom:36px;width:110px;height:110px;border-radius:50%;border:2px solid rgba(255,255,255,.4);background:radial-gradient(circle,rgba(255,255,255,.35) 0 22%,rgba(0,0,0,.2) 23%);pointer-events:none;z-index:2}}
</style></head><body>
{section.replace('</section>', '<div id="joy"></div></section>')}
<script>
const $=s=>document.querySelector(s),show=()=>$('#g3').classList.add('on');
let ac;function beep(f=600){{try{{ac=ac||new AudioContext();ac.resume();const o=ac.createOscillator(),g=ac.createGain(),t=ac.currentTime;o.type='square';o.frequency.value=f;g.gain.setValueAtTime(.06,t);g.gain.exponentialRampToValueAtTime(.001,t+.1);o.connect(g).connect(ac.destination);o.start(t);o.stop(t+.1)}}catch(e){{}}}}
{code}
</script></body></html>
'''
for out in ['craft/src/main/assets/index.html']:
    (root / out).write_text(page)
