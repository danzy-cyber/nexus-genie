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
#cv3{{height:60vh}}
</style></head><body>
{section}
<script>
const $=s=>document.querySelector(s),show=()=>$('#g3').classList.add('on');
let ac;function beep(f=600){{try{{ac=ac||new AudioContext();ac.resume();const o=ac.createOscillator(),g=ac.createGain(),t=ac.currentTime;o.type='square';o.frequency.value=f;g.gain.setValueAtTime(.06,t);g.gain.exponentialRampToValueAtTime(.001,t+.1);o.connect(g).connect(ac.destination);o.start(t);o.stop(t+.1)}}catch(e){{}}}}
{code}
</script></body></html>
'''
for out in ['craft/src/main/assets/index.html']:
    (root / out).write_text(page)
