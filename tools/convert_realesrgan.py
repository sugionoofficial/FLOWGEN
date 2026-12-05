"""Konversi bobot resmi Real-ESRGAN realesr-general-x4v3 (.pth) → ONNX.

Arsitektur SRVGGNetCompact (64 fitur, 32 conv, PReLU, x4 pixel shuffle +
salinan nearest x4 dari input). Input float32 NCHW RGB [0,1], tinggi/lebar
dinamis; output [1,3,4H,4W].
"""
import sys

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F


class SRVGGNetCompact(nn.Module):
    def __init__(self, num_in_ch=3, num_out_ch=3, num_feat=64, num_conv=32, upscale=4):
        super().__init__()
        self.upscale = upscale
        self.body = nn.ModuleList()
        self.body.append(nn.Conv2d(num_in_ch, num_feat, 3, 1, 1))
        self.body.append(nn.PReLU(num_parameters=num_feat))
        for _ in range(num_conv):
            self.body.append(nn.Conv2d(num_feat, num_feat, 3, 1, 1))
            self.body.append(nn.PReLU(num_parameters=num_feat))
        self.body.append(nn.Conv2d(num_feat, num_out_ch * upscale * upscale, 3, 1, 1))
        self.upsampler = nn.PixelShuffle(upscale)

    def forward(self, x):
        out = x
        for m in self.body:
            out = m(out)
        out = self.upsampler(out)
        base = F.interpolate(x, scale_factor=float(self.upscale), mode="nearest")
        return out + base


def main(src, dst):
    sd = torch.load(src, map_location="cpu", weights_only=True)
    if isinstance(sd, dict) and "params_ema" in sd:
        sd = sd["params_ema"]
    elif isinstance(sd, dict) and "params" in sd:
        sd = sd["params"]
    model = SRVGGNetCompact()
    model.load_state_dict(sd, strict=True)
    model.eval()
    dummy = torch.rand(1, 3, 64, 64)
    torch.onnx.export(
        model, dummy, dst,
        input_names=["input"], output_names=["output"],
        dynamic_axes={"input": {2: "h", 3: "w"}, "output": {2: "h4", 3: "w4"}},
        opset_version=17, do_constant_folding=True, dynamo=False,
    )
    # Verifikasi numerik vs onnxruntime pada ukuran tak-persegi.
    import onnxruntime as ort
    sess = ort.InferenceSession(dst, providers=["CPUExecutionProvider"])
    x = torch.rand(1, 3, 48, 80)
    with torch.no_grad():
        ref = model(x).numpy()
    got = sess.run(None, {"input": x.numpy()})[0]
    err = float(np.abs(ref - got).max())
    print("shape", got.shape, "max abs err", err)
    assert got.shape == (1, 3, 192, 320), got.shape
    assert err < 1e-3, err


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
