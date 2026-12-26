"""常驻 CV worker：stdin/stdout JSON 行协议，缓存解码后的图像。"""
import json
import os
import sys


def main():
    import numpy as np
    import wumin.cv as C

    cache = {}

    def load_raw(path):
        """模板要保留 alpha 通道。"""
        try:
            st = os.stat(path)
            key = (path, st.st_mtime_ns, st.st_size)
        except OSError:
            key = (path, 0, 0)
        hit = cache.get("raw:" + path)
        if hit and hit[0] == key:
            return hit[1]
        img = C._imread_raw(path)
        if len(cache) > 6:
            cache.clear()
        cache["raw:" + path] = (key, img)
        return img

    def load(path):
        try:
            st = os.stat(path)
            key = (path, st.st_mtime_ns, st.st_size)
        except OSError:
            key = (path, 0, 0)
        hit = cache.get(path)
        if hit and hit[0] == key:
            return hit[1]
        img = C._imread(path)
        if len(cache) > 3:
            cache.clear()
        cache[path] = (key, img)
        return img

    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            req = json.loads(line)
        except Exception:
            continue
        cmd = req.get("cmd")
        t_start = __import__("time").perf_counter()
        if cmd == "exit":
            break
        try:
            if cmd == "find_image":
                r = C.find_image(load(req["image"]), load_raw(req["template"]),
                                 threshold=req.get("threshold", 0.8),
                                 region=req.get("region", ""),
                                 max_results=req.get("max_results", 5),
                                 scale_min=req.get("scale_min", 1.0),
                                 scale_max=req.get("scale_max", 1.0),
                                 scale_x_min=req.get("scale_x_min"),
                                 scale_x_max=req.get("scale_x_max"),
                                 scale_y_min=req.get("scale_y_min"),
                                 scale_y_max=req.get("scale_y_max"),
                                 steps=req.get("steps", 3),
                                 angle_min=req.get("angle_min", 0.0),
                                 angle_max=req.get("angle_max", 0.0),
                                 angle_steps=req.get("angle_steps", 1))
            elif cmd == "find_color":
                r = C.find_color(load(req["image"]), req["color"],
                                 tolerance=req.get("tolerance", 10),
                                 region=req.get("region", ""),
                                 limit=req.get("limit", 10),
                                 mode=req.get("mode", "all"))
            elif cmd == "find_multi":
                r = C.find_multi_color(load(req["image"]), C.parse_points(req["points"]),
                                       tolerance=req.get("tolerance", 10),
                                       region=req.get("region", ""),
                                       limit=req.get("limit", 10))
            elif cmd == "find_shape":
                r = C.find_shape(load(req["image"]), load_raw(req["template"]),
                                 threshold=req.get("threshold", 0.85),
                                 region=req.get("region", ""),
                                 max_results=req.get("max_results", 5),
                                 min_area_ratio=req.get("min_area_ratio", 0.4),
                                 max_area_ratio=req.get("max_area_ratio", 2.5))
            elif cmd == "find_feature":
                r = C.find_feature(load(req["image"]), load_raw(req["template"]),
                                   method=req.get("method", "SIFT"),
                                   ratio=req.get("ratio", 0.75),
                                   min_matches=req.get("min_matches", 6),
                                   region=req.get("region", ""),
                                   ransac=req.get("ransac", 3.0))
            elif cmd == "find_images":
                paths = [x for x in req["templates"].replace("\n", ";").replace(",", ";").split(";") if x.strip()]
                imgs = [(p_, load_raw(p_)) for p_ in paths]
                im = load(req["image"])
                results = []
                per = []
                for p_, tpl in imgs:
                    try:
                        rr = C.find_image(im, tpl, threshold=req.get("threshold", 0.8),
                                          region=req.get("region", ""),
                                          max_results=req.get("max_results", 3))
                        per.append({"template": p_, "count": rr["count"]})
                        for m in rr["matches"]:
                            item = dict(m); item["template"] = p_
                            results.append(item)
                    except Exception as exc:
                        per.append({"template": p_, "count": 0, "error": str(exc)})
                results.sort(key=lambda m: -m.get("score", 0))
                r = {"ok": True, "count": len(results), "matches": results, "per_template": per}
            elif cmd == "color_at":
                r = C.color_at(load(req["image"]), req["points"], region=req.get("region", ""))
            elif cmd == "color_check":
                r = C.color_check(load(req["image"]), req["x"], req["y"], req["color"],
                                  tolerance=req.get("tolerance", 10), region=req.get("region", ""))
            elif cmd == "color_any":
                r = C.find_color_any(load(req["image"]), req["colors"],
                                     tolerance=req.get("tolerance", 10),
                                     region=req.get("region", ""),
                                     limit=req.get("limit", 10))
            elif cmd == "color_regions":
                r = C.find_color_regions(load(req["image"]), req["color"],
                                         tolerance=req.get("tolerance", 10),
                                         region=req.get("region", ""),
                                         min_area=req.get("min_area", 20),
                                         max_regions=req.get("max_regions", 10))
            elif cmd == "ping":
                r = {"ok": True}
            else:
                r = {"ok": False, "error": "unknown cmd: %s" % cmd}
        except Exception as exc:
            r = {"ok": False, "error": "%s: %s" % (type(exc).__name__, exc)}
        r["ms"] = round((__import__("time").perf_counter() - t_start) * 1000, 1)
        sys.stdout.write(json.dumps(r, ensure_ascii=False) + "\n")
        sys.stdout.flush()


if __name__ == "__main__":
    main()
