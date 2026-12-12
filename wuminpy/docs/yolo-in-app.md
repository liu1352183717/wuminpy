# App 内训练 YOLO（bionic torch，2026-11 实测成功）

不用 proot、不用电脑，直接在 wuminpy 的 bionic Python 3.14 里训练。

## 组成

| 组件 | 版本 | 来源 |
|---|---|---|
| torch | 2.15.0 | Termux `python-torch` deb（给 bionic cp314 编的） |
| torchvision | 0.29.2 | Termux `python-torchvision` deb（abi3 小包） |
| psutil | 7.2.2 | Termux `python-psutil` deb（官方 pip 拒绝 Android） |
| ultralytics | 8.4.215 | pip（纯 Python） |

依赖库：`libtorch_cpu.so`（119MB）+ `libtorch_python.so` + `libandroid-support.so` + abseil/protobuf/openblas/zlib 符号链接。

## 一键安装（推荐）

组件列表里装 **「ML Python（torch 2.15 + ultralytics + matplotlib）」**（119MB）
即可，包含 torch/torchvision/ultralytics/matplotlib、全部依赖、`libandroid-support`、
openblas/protobuf/abseil 以及 `_multiprocessing`/`_posixshmem` shim。

实测：删除组件 1 秒，重新安装 **25 秒**，装完 `import torch` 与 `.pt` 检测均正常。

## 手动安装要点

1. 从清华 Termux 镜像下 deb，`dpkg-deb -x` 解包（**不要用残缺镜像**，坏包只有 7.9MB）；
2. torch 包解到 `usr/lib/python3.14/site-packages/torch`，补齐 `torchgen`、`functorch`、dist-info；
3. 补 `_multiprocessing.py` / `_posixshmem.py` 两个最小 shim（嵌入式 Python 没编这两个模块）；
4. `libz.so.1` 指向 `/system/lib64/libz.so`；
5. `LD_LIBRARY_PATH` 必须包含 `site-packages/torch/lib`（已在 App 环境里固化）。

## 需要的 ultralytics 补丁

| 问题 | 补丁 |
|---|---|
| `cv2.imshow` 不存在（没编 highgui） | `patches.py` 用 `getattr(cv2,"imshow",None)` |
| 平台判断拒绝 Android | `utils/__init__.py` 允许 `platform.system()=="Android"` |
| `ThreadPool` 依赖 sem_open | `data/dataset.py` 在 Android 上用 `ThreadPoolExecutor` |
| 保存模型依赖 polars | `engine/trainer.py` 回退到标准库 csv |

## 实测

- 150 张 64px 图，**2 轮 10.6 秒**，mAP50 0.393（只跑 2 轮的正常水平）；
- 权重正常写出 `best.pt` / `last.pt`（6.2MB）；
- 训练脚本：`/sdcard/PYScripts/示例/yolo_train_app.py`。

## 导出 ONNX

**当前 App 内的 torch 构建导出器不可用**（连最简单的 Linear 模型都会报
`required keyword attribute 'perm' has the wrong type`，是该 bionic 构建的
TorchScript 属性绑定问题），所以 App 内 `torch.onnx.export` / `yolo export` 都失败。

可行做法：

1. **在 proot 里导出**（已验证）：把 App 训练出的 `best.pt` 复制到 proot，
   `yolo export model=best.pt format=onnx imgsz=128`，再把 onnx + 标签 json 放回
   `/sdcard/Download/DSH-Go/models/`；
2. App 内直接推理 `.pt`（`vision_detect` 已支持，需安装资源版本 35+），慢约 2-3 倍；
3. 若要 App 内导出，需要重新编译带完整 ONNX 绑定的 torch（大工程）。

已导出：`/sdcard/Download/DSH-Go/models/app_best_128.onnx`（128px，3 类），
实测 `vision_detect` 正常（square 0.91 / triangle 0.90）。
