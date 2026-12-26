package com.wumin.automation.tool;

import android.content.Context;

import org.json.JSONObject;
import java.util.Locale;

/** B 阶段第三批（前半）：视觉 / OCR / 模型类工具。 */
final class VisionTools {
    private VisionTools() {
    }

    static void install() {
        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "vision_detect"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("vision_detect", "用 ONNX 模型检测图片中的目标（自动读模型输入尺寸/类别名）。",
                        new String[]{"image"},
                        new AgentTools.P().add("image", "string", "图片路径（PNG/JPEG）")
                                .add("model", "string", "模型路径，默认 yolov8n")
                                .add("conf", "number", "置信度阈值，默认 0.25")
                                .add("iou", "number", "NMS IoU 阈值，默认 0.45")
                                .add("size", "integer", "输入尺寸，默认按模型自动")
                                .add("labels", "array", "类别名列表（覆盖 sidecar/COCO）")
                                .add("annotate", "boolean", "是否保存标注图，默认 false")
                                .add("annotate_path", "string", "标注图保存路径")
                                .add("class_aware", "boolean", "NMS 是否按类别分开，默认 true").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                if (a.optString("model", "").toLowerCase(Locale.ROOT).endsWith(".pt")) {
                    return AgentVisionRuntime.ptDetect(context, a);
                }
                return AgentVisionRuntime.visionDetect(context, a);
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ocr_image"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ocr_image", "OCR 识别图片文字（dbnet 检测 + crnn 识别，纯 Python）。",
                        new String[]{"image"},
                        new AgentTools.P().add("image", "string", "图片路径")
                                .add("det_thresh", "number", "检测阈值，默认 0.3")
                                .add("min_score", "number", "识别置信度下限，默认 0")
                                .add("text_only", "boolean", "只返回文本行，默认 false")
                                .add("upright", "boolean", "已知文字正立（跳过方向判断，更快）").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentVisionRuntime.ocrImage(context, AgentTools.requireString(a, "image"), a);
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ocr_screen"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ocr_screen", "截屏并 OCR 识别屏幕文字。",
                        new String[]{},
                        new AgentTools.P().add("min_score", "number", "识别置信度下限，默认 0").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentVisionRuntime.ocrScreen(context, a);
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "mcp_server"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("mcp_server", "MCP 服务信息与控制：查看地址/局域网开关。",
                        new String[]{},
                        new AgentTools.P().add("action", "string", "status | lan_on | lan_off").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentTools.mcpServer(context, a);
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "yolo_export"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("yolo_export", "把 App 内训练的 .pt 导出为 ONNX（dynamo 导出器，在 App 内完成）。",
                        new String[]{"model"},
                        new AgentTools.P().add("model", "string", ".pt 模型路径")
                                .add("imgsz", "integer", "输入尺寸，默认 128")
                                .add("opset", "integer", "ONNX opset，默认 17")
                                .add("output", "string", "输出 onnx 路径（默认 models 目录）").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentVisionRuntime.yoloExport(context, a);
            }
        });
    }
}
