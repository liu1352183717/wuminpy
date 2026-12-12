# 手机端 YOLO 训练（实测记录）

## 结论

| 路线 | 可行性 | 说明 |
|---|---|---|
| 手机 App 的 bionic Python 装 torch | ❌ | PyPI 无 Android 轮子 |
| proot Ubuntu（glibc aarch64）装 torch | ✅ | `torch 2.10.0+cpu`，8 线程 |
| ultralytics 官方 YOLOv8 | ❌ | 依赖 opencv，aarch64 无新版轮子 |
| 自写 YOLOv8 风格模型（本文） | ✅ | 手机 CPU 上 80 轮约 18 分钟 |

真 YOLOv8n 训练需要 GPU 与数小时，手机不现实；这里用相同机制（网格分配、anchor-free
框回归、IoU、NMS）实现了一个可训练的小检测器，产物 ONNX 可被 App 直接推理。

## 环境

```bash
python3 -m pip install --index-url https://pypi.tuna.tsinghua.edu.cn/simple \
  torch==2.10.0 numpy pillow onnx
```

（不要装 torchvision，0.24 与 torch 2.10 版本冲突；本方案也不需要。）

## 训练

```bash
python3 dataset.py data                 # 生成合成 YOLO 格式数据集
python3 yolov8_lite.py data 80          # 训练 80 轮并导出 yolo_lite.onnx
```

模型：Conv-BN-SiLU 主干 + C2f + 单尺度检测头（stride 16），输出 `(1, 4+nc, N)`，
与 YOLOv8 后处理兼容（框为输入图像素坐标，类别为 sigmoid）。

## 实测指标（合成三分类，128×128，150 训练 / 40 验证）

| 指标 | 训练集 | 验证集 |
|---|---|---|
| 分类正确 P / R / F1 | 0.49 / 0.49 / 0.49 | 0.36 / 0.35 / 0.35 |
| 定位命中（不看类别） | ~78% | ~78% |

## 踩过的坑

1. **stride 写错**：8×8 特征图对应 stride 16，不是 8 → 框回归目标错位、模型学"平均框"。
2. **框宽高被限死**：`sigmoid × stride` 最大只有 8 像素，改为 `sigmoid × 输入尺寸`。
3. **objectness 与分类打架**：用 `max(cls)` 代理 objectness 会让所有类别一起升高，
   去掉 objectness 项、让分类概率直接承担置信度。
4. **focal loss**：背景格子远多于正样本，用 focal 抑制背景。

## 在 App 里推理

```python
import wumin_ml as ml
ml.detect_file("/sdcard/.../test.jpg",
               "/sdcard/Download/DSH-Go/yolo/yolo_lite.onnx",
               size=128, labels=["circle", "square", "triangle"])
```

`wumin_ml` 已支持 `size` 与 `labels` 参数以适配自定义模型。

## 预训练权重增量训练（实验）

**已验证可行**：不装 ultralytics，用自定义 unpickler 读取官方 `yolov8n.pt`：

```python
ckpt = torch.load("yolov8n.pt", pickle_module=PickleModule, weights_only=False)
sd = ckpt["model"].state_dict()   # 355 个张量
```

配合 `yolov8n_arch.py`（按 ultralytics 结构复现）可 **355/355 权重全部加载**，
输出与官方 `yolov8n.onnx` 对比框位置误差约 2px，说明结构一致。

### 现状

- 换 3 类头、冻结主干、只训颈部+头：40 轮 113 秒能跑完；
- 但使用简化损失（中心点分配 + CIoU）时**框回归未收敛**（ciou 停滞在 0.04）。

### 要跑通增量训练，还差

1. **TaskAlignedAssigner**（按分类分×IoU 动态分配正样本），替代固定网格分配；
2. **DFL 损失**（分布式焦点损失）替代直接 CIoU；
3. 训练轮数 300+、学习率 warmup，预计手机端 1-2 小时/次。

在此之前，从零训练的小模型（`yolov8_lite.py`）仍是最可用的方案。

## 真 YOLOv8 训练在手机上跑通（2026-11-15 实测）

## 环境（proot Ubuntu，glibc aarch64）

```bash
# opencv 有现成 aarch64 abi3 轮子，不需要编译
python3 -m pip install --index-url https://pypi.tuna.tsinghua.edu.cn/simple \
  opencv-python-headless torch==2.10.0 torchvision==0.25.0 onnx
python3 -m pip install --no-deps ultralytics
python3 -m pip install matplotlib pandas seaborn scipy pyyaml requests tqdm psutil \
  py-cpuinfo ultralytics-thop ultralytics-platform polars
```

版本：torch 2.10.0+cpu / torchvision 0.25.0 / opencv 5.0.0 / ultralytics 8.4.213

> 注意：`torchvision` 必须和 torch 版本配对（0.25 ↔ 2.10），否则 pip 解析冲突；
> `polars` 不装会在训练结束保存结果时崩溃。

## 训练（增量微调）

```bash
yolo detect train model=yolov8n.pt data=data.yaml epochs=30 imgsz=128 batch=8 \
  workers=0 device=cpu plots=False
```

实测：150 张图、30 轮 **3.3 分钟**，mAP50 **0.954** / mAP50-95 **0.845**。

## 继续增量训练（新场景数据）

```bash
yolo detect train model=runs/detect/ft/weights/best.pt data=data2.yaml epochs=10 \
  imgsz=128 batch=8 workers=0 device=cpu
```

实测：新场景 10 轮 **29 秒**，新数据 mAP50 **0.995**；原数据 mAP50 0.935（轻微遗忘）。

## 导出与 App 推理

```bash
yolo export model=runs/detect/ft/weights/best.pt format=onnx imgsz=128 opset=17
# 导出后 mAP 不变（0.955），说明导出无损
```

App 侧（onnxruntime 组件）：

```python
import wumin_ml as ml
ml.detect_file(img, "/sdcard/Download/DSH-Go/models/shapes_yolov8.onnx",
               size=128, labels=["circle", "square", "triangle"])
```

实测 App 内推理：`triangle 0.93 / square 0.86`，坐标与 GT 一致。

## 为什么训练在 proot、推理在 App

- App 自带 Python 是 bionic，PyPI 没有 Android 版 torch，源码编译 torch 到 Android 不现实；
- proot 是同一台手机上的 glibc 环境，torch/ultralytics 都有现成轮子；
- 训练产物 ONNX 与平台无关，App 用 onnxruntime 直接推理。

## 在 App 内编译 OpenCV（bionic，2026-11 实测成功）

不依赖 opencv-python 打包脚本，直接用 CMake + NDK 编译：

```bash
P=$HOME/..                       # .../files
NDK=$HOME/ndk/android-ndk-r29/toolchains/llvm/prebuilt/linux-arm64
TC="--target=aarch64-linux-android24 --sysroot=$NDK/sysroot"
cmake -G Ninja -S opencv -B build \
  -DCMAKE_MAKE_PROGRAM=$P/usr/bin/ninja \
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_SYSTEM_NAME=Linux -DCMAKE_SYSTEM_PROCESSOR=aarch64 \
  -DCMAKE_C_COMPILER=$NDK/bin/clang -DCMAKE_CXX_COMPILER=$NDK/bin/clang++ \
  -DCMAKE_C_FLAGS="$TC" -DCMAKE_CXX_FLAGS="$TC" \
  -DCMAKE_SHARED_LINKER_FLAGS="$TC -llog -L$P/usr/lib -lpython3.14" \
  -DBUILD_LIST=core,imgproc,imgcodecs,python3 -DBUILD_SHARED_LIBS=ON \
  -DBUILD_opencv_python3=ON -DPYTHON3_LIBRARY=<APK>/lib/arm64/libpython3.14.so \
  -DPYTHON3_INCLUDE_DIR=$P/usr/include/python3.14 \
  -DPYTHON3_NUMPY_INCLUDE_DIRS=$(python3 -c "import numpy;print(numpy.get_include())")
cmake --build build -j4 && cmake --install build --prefix $P/usr
```

关键点：

1. `CMAKE_SYSTEM_NAME=Linux` 让 OpenCV 走 Linux 分支（Android 分支会**禁用** Python 绑定）；
2. NDK 的 `aarch64-linux-android24-clang` 包装脚本 shebang 是 `#!/usr/bin/env sh`，Android 上没有 `/usr/bin/env`，必须直接用 `clang` + `--target/--sysroot`；
3. 链接必须显式加 `-lpython3.14`（否则报 `_Py_NoneStruct` 找不到）和 `-llog`；
4. OpenCV 的 `OpenCVDetectPython.cmake` 需注入 PYTHON3 变量（本仓库构建脚本已包含）。

## 检测流水线性能（2026-11 实测，810x1080 / 128 输入）

| 阶段 | 耗时 |
|---|---|
| 解码（cv2/PIL） | 10.6 ms |
| 预处理（letterbox） | 9.8 ms |
| 推理（yolov8n 640） | 86.7 ms |
| 后处理（NMS 等） | ~13 ms |

优化结论：

1. 解码优化收益很小（整条链路只占 ~10ms）；瓶颈在推理；
2. 线程数 4→8 几乎无提升（107ms → 104ms）；
3. int8 动态量化不可用：当前 ORT Android 构建缺 `ConvInteger` 实现（需 XNNPACK EP）；
4. **降输入尺寸最有效**：导出 320 模型后 37ms（640 是 156ms），约 4 倍加速，精度略降。

### 两种模型的取舍

| 模型 | bus | 4K | zidane | 检出（bus） |
|---|---|---|---|---|
| yolov8n.onnx (640) | 156 ms | 154 ms | 126 ms | 5（含 1 bus） |
| yolov8n_320.onnx | **37 ms** | **80 ms** | **34 ms** | 6（含 1 bus） |

屏幕实时检测建议用 320 版；需要抓小目标时用 640。

产物：`usr/lib/libopencv_{core,imgproc,imgcodecs,flann,geometry}.so*`（16MB）
+ `usr/lib/python3.14/site-packages/cv2/`（含 `cv2.cpython-314-aarch64-linux-android.so`）。
