#!/usr/bin/env python3
"""Where the paint is on each car picture: app/assets/car_*.png -> app/assets/paint_*.png (grey, white = paint).

The pictures are grey, with the paint much brighter than glass, cabin and trim, so the paint is the bright areas joined to the
bonnet, tailgate or a mirror (SEEDS, checked by eye). Gaps between panels count as paint: they're a dark line in any colour.
Needs numpy, scipy and Pillow. Run it again only when a picture changes, and look at the result (tools/preview: 26-*)."""
import os
import numpy as np
from PIL import Image
from scipy import ndimage as nd

HERE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "assets")
# x, y in the picture, one on each separate painted part
SEEDS = {
    "car_top.png": [(90, 172), (245, 21), (247, 330)],
    "car_top_ev6.png": [(90, 172), (690, 172)],
    "car_top_ioniq6.png": [(90, 172)],
    "car_top_niro.png": [(90, 172), (330, 36), (480, 36), (330, 313), (480, 313), (717, 172), (270, 20), (270, 326)],
}
BRIGHT = 42

for name, seeds in SEEDS.items():
    a = np.asarray(Image.open(os.path.join(HERE, name)).convert("RGBA")).astype(float)
    light = a[..., :3] @ [.299, .587, .114]
    solid = a[..., 3] > 127
    lab, _ = nd.label((light > BRIGHT) & solid)
    m = np.zeros(light.shape, bool)
    for x, y in seeds:
        assert lab[y, x], (name, x, y, "not on paint")
        m |= lab == lab[y, x]
    m = nd.binary_closing(m, np.ones((3, 3)), iterations=2) & solid
    m = nd.binary_dilation(m, iterations=1)           # the soft edge of the paint too, or it stays grey
    soft = nd.gaussian_filter(m.astype(float), 0.7)
    out = os.path.join(HERE, name.replace("car_top", "paint"))
    Image.fromarray((soft * 255).round().astype(np.uint8), "L").save(out)
    print(os.path.basename(out), os.path.getsize(out), "bytes, hood", round(float(np.median(light[100:250, 40:140]))))
