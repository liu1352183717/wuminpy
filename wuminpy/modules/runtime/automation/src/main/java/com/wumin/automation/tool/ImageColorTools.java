package com.wumin.automation.tool;

import android.content.Context;

import org.json.JSONObject;

/** B 阶段第三批（后半）：找图 / 找色工具与模型列表。 */
final class ImageColorTools {
    private ImageColorTools() {
    }

    private interface Props {
        JSONObject build() throws Exception;
    }

    private static void registerCv(String name, String description, String[] required,
                                  Props props, String kind) {
        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return name; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool(name, description, required, props.build());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentVisionRuntime.cvFind(context, a, kind);
            }
        });
    }

    static void install() {
        registerCv("image_find", "找图：模板匹配（OpenCV），image 为空则截屏。",
                new String[]{"template"},
                () -> new AgentTools.P().add("template", "string", "模板图片路径")
                        .add("image", "string", "被搜索图片，空=截屏")
                        .add("threshold", "number", "相似度阈值 0-1，默认 0.8")
                        .add("region", "string", "搜索区域 x,y,w,h")
                        .add("max_results", "integer", "最多返回几个，默认 5")
                        .add("scale_min", "number", "最小缩放，默认 1.0")
                        .add("scale_max", "number", "最大缩放，默认 1.0")
                        .add("scale_x_min", "number", "横向最小缩放（拉伸）")
                        .add("scale_x_max", "number", "横向最大缩放")
                        .add("scale_y_min", "number", "纵向最小缩放")
                        .add("scale_y_max", "number", "纵向最大缩放")
                        .add("steps", "integer", "每轴采样步数，默认 3")
                        .add("angle_min", "number", "最小旋转角（度）")
                        .add("angle_max", "number", "最大旋转角（度）")
                        .add("angle_steps", "integer", "旋转采样数，默认 1").json(),
                "image");

        registerCv("image_find_multi", "多图查找：一次匹配多个模板，返回各自命中。",
                new String[]{"templates"},
                () -> new AgentTools.P().add("templates", "string", "模板路径，分号/逗号分隔")
                        .add("image", "string", "被搜索图片，空=截屏")
                        .add("threshold", "number", "阈值，默认 0.8")
                        .add("max_results", "integer", "每个模板最多几个，默认 3")
                        .add("region", "string", "搜索区域 x,y,w,h").json(),
                "multi_img");

        registerCv("color_at", "取色：读取若干个坐标的像素颜色（#RRGGBB）。",
                new String[]{"points"},
                () -> new AgentTools.P().add("points", "string", "坐标，如 100,200;300,400")
                        .add("image", "string", "图片，空=截屏")
                        .add("region", "string", "区域 x,y,w,h").json(),
                "at");

        registerCv("color_check", "判断某个点的颜色是否接近目标色。",
                new String[]{"x", "y", "color"},
                () -> new AgentTools.P().add("x", "integer", "横坐标")
                        .add("y", "integer", "纵坐标")
                        .add("color", "string", "目标色 #RRGGBB")
                        .add("tolerance", "integer", "容差，默认 10")
                        .add("image", "string", "图片，空=截屏").json(),
                "check");

        registerCv("color_find_any", "多颜色匹配：同时找多种颜色。",
                new String[]{"colors"},
                () -> new AgentTools.P().add("colors", "string", "颜色列表，逗号分隔 #ff0000,#00ff00")
                        .add("image", "string", "图片，空=截屏")
                        .add("tolerance", "integer", "容差，默认 10")
                        .add("limit", "integer", "最多返回点数，默认 10")
                        .add("region", "string", "区域 x,y,w,h").json(),
                "any");

        registerCv("color_find_regions", "找色并聚类成色块（返回 bbox），适合按钮/色块。",
                new String[]{"color"},
                () -> new AgentTools.P().add("color", "string", "颜色 #RRGGBB")
                        .add("image", "string", "图片，空=截屏")
                        .add("tolerance", "integer", "容差，默认 10")
                        .add("region", "string", "区域 x,y,w,h")
                        .add("min_area", "integer", "最小像素面积，默认 20")
                        .add("max_regions", "integer", "最多返回几个，默认 10").json(),
                "regions");

        registerCv("feature_find", "特征点匹配（SIFT/ORB + 单应）：支持旋转、缩放、拉伸、透视。",
                new String[]{"template"},
                () -> new AgentTools.P().add("template", "string", "模板图片路径")
                        .add("image", "string", "被搜索图片，空=截屏")
                        .add("method", "string", "SIFT 或 ORB，默认 SIFT")
                        .add("ratio", "number", "Lowe 比率，默认 0.75")
                        .add("min_matches", "integer", "最少好匹配数，默认 6")
                        .add("region", "string", "搜索区域 x,y,w,h")
                        .add("ransac", "number", "RANSAC 阈值，默认 3.0").json(),
                "feature");

        registerCv("shape_find", "轮廓形状匹配（Hu 矩，旋转/缩放不敏感），适合图标/按钮。",
                new String[]{"template"},
                () -> new AgentTools.P().add("template", "string", "模板图片路径")
                        .add("image", "string", "被搜索图片，空=截屏")
                        .add("threshold", "number", "相似度阈值 0-1，默认 0.85")
                        .add("region", "string", "搜索区域 x,y,w,h")
                        .add("max_results", "integer", "最多返回几个，默认 5")
                        .add("min_area_ratio", "number", "面积比下限，默认 0.4")
                        .add("max_area_ratio", "number", "面积比上限，默认 2.5").json(),
                "shape");

        registerCv("color_find", "找色：按颜色找像素点（带容差），image 为空则截屏。",
                new String[]{"color"},
                () -> new AgentTools.P().add("color", "string", "颜色 #RRGGBB")
                        .add("image", "string", "被搜索图片，空=截屏")
                        .add("tolerance", "integer", "容差，默认 10")
                        .add("region", "string", "搜索区域 x,y,w,h")
                        .add("limit", "integer", "最多返回点数，默认 10")
                        .add("mode", "string", "all | first，默认 all").json(),
                "color");

        registerCv("color_find_multi", "多点找色：points 形如 0,0,#ff0000;10,5,#00ff00。",
                new String[]{"points"},
                () -> new AgentTools.P().add("points", "string", "偏移+颜色列表")
                        .add("image", "string", "被搜索图片，空=截屏")
                        .add("tolerance", "integer", "容差，默认 10")
                        .add("region", "string", "搜索区域 x,y,w,h")
                        .add("limit", "integer", "最多返回点数，默认 10").json(),
                "multi");

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "models_list"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("models_list", "列出可用的 ONNX 模型（含输入尺寸、类别数与 sidecar 标签）。",
                        new String[]{},
                        new AgentTools.P().add("dir", "string", "扫描目录，默认模型目录").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentVisionRuntime.modelsList(context, a.optString("dir", ""));
            }
        });
    }
}
