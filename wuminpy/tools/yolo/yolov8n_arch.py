"""复现 ultralytics YOLOv8n 结构，用于加载官方预训练权重做增量训练。

只用 torch，不依赖 ultralytics / opencv。
"""
import torch
import torch.nn as nn
import torch.nn.functional as F


def autopad(k, p=None):
    return k // 2 if p is None else p


class Conv(nn.Module):
    default_act = nn.SiLU()

    def __init__(self, c1, c2, k=1, s=1, p=None, g=1, act=True):
        super().__init__()
        self.conv = nn.Conv2d(c1, c2, k, s, autopad(k, p), groups=g, bias=False)
        self.bn = nn.BatchNorm2d(c2)
        self.act = self.default_act if act is True else act if isinstance(act, nn.Module) else nn.Identity()

    def forward(self, x):
        return self.act(self.bn(self.conv(x)))


class Bottleneck(nn.Module):
    def __init__(self, c1, c2, shortcut=True, g=1, k=(3, 3), e=0.5):
        super().__init__()
        c_ = int(c2 * e)
        self.cv1 = Conv(c1, c_, k[0], 1)
        self.cv2 = Conv(c_, c2, k[1], 1, g=g)
        self.add = shortcut and c1 == c2

    def forward(self, x):
        return x + self.cv2(self.cv1(x)) if self.add else self.cv2(self.cv1(x))


class C2f(nn.Module):
    def __init__(self, c1, c2, n=1, shortcut=False, g=1, e=0.5):
        super().__init__()
        self.c = int(c2 * e)
        self.cv1 = Conv(c1, 2 * self.c, 1, 1)
        self.cv2 = Conv((2 + n) * self.c, c2, 1)
        self.m = nn.ModuleList(Bottleneck(self.c, self.c, shortcut, g, k=(3, 3), e=1.0)
                               for _ in range(n))

    def forward(self, x):
        y = list(self.cv1(x).chunk(2, 1))
        y.extend(m(y[-1]) for m in self.m)
        return self.cv2(torch.cat(y, 1))


class SPPF(nn.Module):
    def __init__(self, c1, c2, k=5):
        super().__init__()
        c_ = c1 // 2
        self.cv1 = Conv(c1, c_, 1, 1)
        self.cv2 = Conv(c_ * 4, c2, 1, 1)
        self.m = nn.MaxPool2d(kernel_size=k, stride=1, padding=k // 2)

    def forward(self, x):
        x = self.cv1(x)
        y1 = self.m(x)
        y2 = self.m(y1)
        return self.cv2(torch.cat((x, y1, y2, self.m(y2)), 1))


class DFL(nn.Module):
    def __init__(self, c1=16):
        super().__init__()
        self.conv = nn.Conv2d(c1, 1, 1, bias=False).requires_grad_(False)
        self.conv.weight.data[:] = nn.Parameter(torch.arange(c1, dtype=torch.float).view(1, c1, 1, 1))

    def forward(self, x):
        b, _, a = x.shape
        return self.conv(x.view(b, 4, self.conv.weight.shape[1], a).transpose(2, 1).softmax(1)).view(b, 4, a)


class Detect(nn.Module):
    def __init__(self, nc=80, reg_max=16, ch=()):
        super().__init__()
        self.nc = nc
        self.nl = len(ch)
        self.reg_max = reg_max
        self.no = nc + reg_max * 4
        self.stride = torch.tensor([8.0, 16.0, 32.0])
        c2 = max(16, ch[0] // 4, reg_max * 4)
        c3 = max(ch[0], min(nc, 100))
        self.cv2 = nn.ModuleList(
            nn.Sequential(Conv(x, c2, 3), Conv(c2, c2, 3), nn.Conv2d(c2, 4 * reg_max, 1))
            for x in ch)
        self.cv3 = nn.ModuleList(
            nn.Sequential(Conv(x, c3, 3), Conv(c3, c3, 3), nn.Conv2d(c3, nc, 1))
            for x in ch)
        self.dfl = DFL(reg_max)

    def forward(self, xs):
        outs = []
        for i, x in enumerate(xs):
            b, _, h, w = x.shape
            outs.append(self.cv2[i](x).view(b, 4 * self.reg_max, h * w))
            outs.append(self.cv3[i](x).view(b, self.nc, h * w))
        return outs

    def decode(self, outs):
        """返回 boxes(B,4,N, 像素坐标), cls(B,nc,N), anchors 网格信息。"""
        boxes, scores, strides, anchors = [], [], [], []
        for i in range(self.nl):
            b, s = outs[2 * i], outs[2 * i + 1]
            n = b.shape[2]
            side = int(n ** 0.5)
            d = self.dfl(b)                                  # B,4,N
            gy = torch.arange(side, dtype=b.dtype).repeat_interleave(side)
            gx = torch.arange(side, dtype=b.dtype).repeat(side)
            anchor = torch.stack([gx + 0.5, gy + 0.5], 0).unsqueeze(0)  # 1,2,N
            stride = self.stride[i]
            xyxy = dist2bbox(d, anchor, dim=1) * stride      # B,4,N
            boxes.append(xyxy)
            scores.append(s.sigmoid())
            strides.append(torch.full((b.shape[0], 1, n), float(stride)))
            anchors.append(anchor)
        boxes = torch.cat(boxes, 2)
        return boxes, torch.cat(scores, 2), torch.cat(strides, 2), torch.cat(anchors, 2)


def dist2bbox(distance, anchor_points, dim=-1):
    lt, rb = distance.chunk(2, dim)
    x1y1 = anchor_points - lt
    x2y2 = anchor_points + rb
    return torch.cat((x1y1, x2y2), dim)


class YOLOv8n(nn.Module):
    def __init__(self, nc=80):
        super().__init__()
        self.nc = nc
        self.model = nn.Sequential(
            Conv(3, 16, 3, 2),          # 0
            Conv(16, 32, 3, 2),         # 1
            C2f(32, 32, 1, True),       # 2
            Conv(32, 64, 3, 2),         # 3
            C2f(64, 64, 2, True),       # 4
            Conv(64, 128, 3, 2),        # 5
            C2f(128, 128, 2, True),     # 6
            Conv(128, 256, 3, 2),       # 7
            C2f(256, 256, 1, True),     # 8
            SPPF(256, 256, 5),          # 9
            nn.Upsample(scale_factor=2, mode="nearest"),   # 10
            nn.Identity(),              # 11 concat
            C2f(384, 128, 1, False),    # 12
            nn.Upsample(scale_factor=2, mode="nearest"),   # 13
            nn.Identity(),              # 14 concat
            C2f(192, 64, 1, False),     # 15
            Conv(64, 64, 3, 2),         # 16
            nn.Identity(),              # 17 concat
            C2f(192, 128, 1, False),    # 18
            Conv(128, 128, 3, 2),       # 19
            nn.Identity(),              # 20 concat
            C2f(384, 256, 1, False),    # 21
        )
        self.detect = Detect(nc=nc, reg_max=16, ch=(64, 128, 256))

    def backbone_forward(self, x):
        m = self.model
        x0 = m[0](x)
        x1 = m[1](x0)
        x2 = m[2](x1)
        x3 = m[3](x2)
        x4 = m[4](x3)      # P3
        x5 = m[5](x4)
        x6 = m[6](x5)      # P4
        x7 = m[7](x6)
        x8 = m[8](x7)
        x9 = m[9](x8)      # P5
        x10 = m[10](x9)
        x12 = m[12](torch.cat([x10, x6], 1))
        x13 = m[13](x12)
        x15 = m[15](torch.cat([x13, x4], 1))
        x16 = m[16](x15)
        x18 = m[18](torch.cat([x16, x12], 1))
        x19 = m[19](x18)
        x21 = m[21](torch.cat([x19, x9], 1))
        return [x15, x18, x21]

    def forward(self, x, img_size=None):
        outs = self.detect(self.backbone_forward(x))
        return outs
