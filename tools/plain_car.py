#!/usr/bin/env python3
"""app/assets/car_top_plain.png: a car of no make, seen from above, front to the left, for a car Kilowatch has no picture of.
Drawn here from scratch (AGPL, like the code). Same size and place as the licensed ones: 760 x 391, body x 5-723, y 28-318.
Needs rsvg-convert."""
import os
import subprocess

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "app", "assets", "car_top_plain.png")


def both(d):   # the lower half is the upper one turned over: y -> 346 - y
    return f'<g>{d}</g><g transform="matrix(1 0 0 -1 0 346)">{d}</g>'


SVG = f'''<svg xmlns="http://www.w3.org/2000/svg" width="760" height="391" viewBox="0 0 760 391">
<defs>
 <linearGradient id="b" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#3f4243"/><stop offset=".14" stop-color="#5d6061"/>
  <stop offset=".5" stop-color="#666a6b"/><stop offset=".86" stop-color="#5d6061"/><stop offset="1" stop-color="#3a3d3e"/></linearGradient>
 <linearGradient id="g" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#0c0f11"/><stop offset="1" stop-color="#1a1e21"/></linearGradient>
 <filter id="s" x="-10%" y="-10%" width="120%" height="130%"><feGaussianBlur stdDeviation="9"/></filter>
</defs>
<path d="M60 60 H670 Q716 100 716 190 T660 332 H90 Q20 300 14 200 Z" fill="#000" opacity=".35" filter="url(#s)"/>
{both('<path d="M214 34 L232 8 Q237 1 246 3 L262 8 Q267 10 264 16 L252 36 Z" fill="#55595a" stroke="#26292a" stroke-width="1.5"/>')}
<path d="M5 173 C5 112 12 82 34 58 C54 38 92 30 150 29 C260 27 300 34 400 33 C480 32 560 27 622 32 C676 37 706 58 715 96 C721 122 723 148 723 173
 C723 198 721 224 715 250 C706 288 676 309 622 314 C560 319 480 314 400 313 C300 312 260 319 150 317 C92 316 54 308 34 288 C12 264 5 234 5 173 Z"
 fill="url(#b)" stroke="#232627" stroke-width="2"/>
<path d="M192 62 C300 50 480 50 596 66 C606 100 610 140 610 173 C610 206 606 246 596 280 C480 296 300 296 192 284 C166 250 156 212 156 173 C156 134 166 96 192 62 Z" fill="#0b0d0f"/>
{both('<path d="M210 50 C320 39 470 40 586 52 L572 60 C470 50 320 50 226 58 Z" fill="url(#g)"/><path d="M396 42 V54" stroke="#4a4e50" stroke-width="5"/>')}
<path d="M196 66 C172 100 164 138 164 173 C164 208 172 246 196 280 L246 262 C232 232 226 202 226 173 C226 144 232 114 246 84 Z" fill="url(#g)"/>
<path d="M560 70 L606 78 C612 110 614 142 614 173 C614 204 612 236 606 268 L560 276 C570 240 574 206 574 173 C574 140 570 106 560 70 Z" fill="#5a5e5f"/>
<path d="M622 84 C640 92 650 130 650 173 C650 216 640 254 622 262 C630 230 632 200 632 173 C632 146 630 116 622 84 Z" fill="url(#g)"/>
{both('<path d="M150 88 C110 92 60 104 26 128" fill="none" stroke="#3e4243" stroke-width="2"/>')}
{both('<path d="M22 78 C30 62 46 50 70 43 L78 50 C56 58 42 68 34 84 Z" fill="#8c9193" opacity=".55"/><path d="M716 104 C712 78 700 60 682 49 L674 56 C690 66 700 82 704 106 Z" fill="#7b3a38" opacity=".6"/>')}
</svg>'''
subprocess.run(["rsvg-convert", "-w", "760", "-h", "391", "-o", OUT, "-"], input=SVG.encode(), check=True)
