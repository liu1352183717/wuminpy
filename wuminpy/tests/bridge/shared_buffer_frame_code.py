# 单帧图像：Python 写 1080x2340 ARGB_8888 像素 → Java Bitmap.copyPixelsFromBuffer(共享 ByteBuffer)
# 以及反方向 Bitmap.copyPixelsToBuffer → Python memoryview 读。经 python_eval engine=app 执行。
# 用正式 API wumin.util.shared_buffer；第一次跑请先安装支持该模块的 APK。
import json
import time

from wumin.util import shared_buffer
from wumin.bridge import JavaClass

Bitmap = JavaClass("android.graphics.Bitmap")
Config = JavaClass("android.graphics.Bitmap$Config")

W, H = 1080, 2340
SIZE = W * H * 4

out = {}
with shared_buffer.create(SIZE) as sb:
    fill = bytes([0, 0, 0, 255]) * (W * H)   # 全黑不透明：ARGB_8888 内存序 B,G,R,A

    t0 = time.perf_counter()
    sb.view[:] = fill
    out["py_write_ms"] = round((time.perf_counter() - t0) * 1000, 2)

    bmp = Bitmap.createBitmap(W, H, Config.ARGB_8888)
    sb.buffer.position(0)
    sb.buffer.limit(SIZE)
    t0 = time.perf_counter()
    bmp.copyPixelsFromBuffer(sb.buffer)
    out["copyPixelsFromBuffer_ms"] = round((time.perf_counter() - t0) * 1000, 2)

    out["size"] = SIZE
    out["bitmapBytes"] = bmp.getByteCount()
    out["pixel_0_0"] = hex(bmp.getPixel(0, 0) & 0xFFFFFFFF)
    out["pixels_match_black"] = hex(bmp.getPixel(W // 2, H // 2) & 0xFFFFFFFF)

    # 反向：Java 填色 → copyPixelsToBuffer → Python 读字节
    bmp2 = Bitmap.createBitmap(W, H, Config.ARGB_8888)
    bmp2.eraseColor(-15648718)  # 0xFF113832 的有符号 int 形式（超 int 范围会被桥接当 long）
    sb.buffer.position(0)
    sb.buffer.limit(SIZE)
    t0 = time.perf_counter()
    bmp2.copyPixelsToBuffer(sb.buffer)
    out["copyPixelsToBuffer_ms"] = round((time.perf_counter() - t0) * 1000, 2)
    out["py_read_rgba"] = [sb.view[0], sb.view[1], sb.view[2], sb.view[3]]
    out["py_read_mid_rgba"] = [sb.view[SIZE // 2], sb.view[SIZE // 2 + 1],
                               sb.view[SIZE // 2 + 2], sb.view[SIZE // 2 + 3]]

print("SHARED_FRAME_JSON=" + json.dumps(out, ensure_ascii=False))
