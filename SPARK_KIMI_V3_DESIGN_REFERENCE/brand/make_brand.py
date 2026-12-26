from pathlib import Path
import re
root=Path(__file__).parent
dist=root.parent/'dist'
# The silhouette is deliberately asymmetric: one swept-off peak, low rounded shoulder,
# an off-centre pair of eyes, and the little detached ember of the same radius system.
body="M 28,49 C 34,43 37,35 38,28 C 38.3,25.9 40.2,25.6 41.9,27.1 C 47,31.8 49.9,36.2 49.8,43 C 58.9,38.2 65.1,29.3 66.3,19.1 C 66.6,16.9 68.5,16.3 70.0,18.3 C 78.9,30.2 86.9,38.7 90,52.3 C 95.1,72.4 80.4,88.8 60.8,91.6 C 42.8,94.1 24.7,85.3 21.3,72.4 C 18.8,63.4 22.1,55.3 28,49 Z"
eyes="M 54.2,56.9 C 53.8,52.9 56.9,50.7 60.7,51.8 C 65.3,53 68.1,59.7 66.7,65.6 C 65.9,69.6 62.9,71.2 59.4,69.4 C 55.8,67.3 54.4,61.8 54.2,56.9 Z M 77.3,55.0 C 78.3,51.8 80.4,51.4 82.4,53.0 C 85.1,55.2 86.1,61.3 84.9,65 C 83.8,68.3 81.6,68.7 79.6,66.8 C 77.4,64.7 76.4,58.4 77.3,55.0 Z"
shade="M 28,50 C 24,57 22,64 24,70 C 29,83 43,89 59,88 C 65,87.6 69,86 72,84 C 56,87 39,79.7 34,69 C 30,61 33,54 28,50 Z"
def form(fill, shadefill, ember):
    return f'<path fill="{fill}" fill-rule="evenodd" d="{body} {eyes}"/><path fill="{shadefill}" opacity=".21" d="{shade}"/><circle cx="87.5" cy="23.5" r="3.15" fill="{ember}"/>'
def svg(content, view="0 0 108 108"):
    return '<svg xmlns="http://www.w3.org/2000/svg" viewBox="'+view+'">'+content+'</svg>'
dist.joinpath('spark-mascot.svg').write_text(svg(form('#222427','#71757b','#e56d49')))
# Launcher refinements: softer continuous corners, mark scaled up with optical margins,
# one modest warm ember inside the logo rather than an OS-like notification badge.
def launcher(bg, mark, facet, signal):
    figure=form(mark,facet,signal).replace('cx="87.5" cy="23.5" r="3.15"','cx="83.8" cy="23.3" r="2.85"')
    return svg(f'<rect x="1" y="1" width="106" height="106" rx="29" fill="{bg}"/><g transform="translate(4 4.5) scale(.91)">{figure}</g>')
dist.joinpath('spark-icon.svg').write_text(launcher('#17181a','#f0f1f2','#8a8c90','#ed7854'))
dist.joinpath('spark-icon-light.svg').write_text(launcher('#edefef','#18191b','#737780','#d65332'))
root.joinpath('symbol.txt').write_text('<symbol id="i-flame" viewBox="0 0 108 108"><g stroke="none">'+form('currentColor','var(--paper, #141517)','var(--spark-signal, #e56d49)')+'</g></symbol>')
