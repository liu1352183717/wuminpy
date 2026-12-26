import os
import re
import yaml
from typing import Dict, List, Optional
from ..core.bridge import get_skills_dir

class SkillLoader:
    def __init__(self):
        self.skills_dir = get_skills_dir()
        self.skills_metadata: List[Dict] = []
        self.skill_contents: Dict[str, str] = {}

    def scan_skills(self) -> List[Dict]:
        self.skills_metadata.clear()
        if not self.skills_dir or not os.path.isdir(self.skills_dir):
            return []

        # 递归遍历所有目录，找出包含 SKILL.md 的目录作为技能
        for root, dirs, files in os.walk(self.skills_dir):
            if "SKILL.md" in files:
                # 计算相对于 skills_dir 的路径作为技能 ID
                rel_path = os.path.relpath(root, self.skills_dir)
                # 在 Windows 上统一路径分隔符为 '/'
                skill_id = rel_path.replace(os.sep, '/')
                if skill_id == '.':
                    skill_id = ''  # 如果根目录本身有 SKILL.md，用空字符串表示（一般不会）
                skill_md_path = os.path.join(root, "SKILL.md")
                meta = self._parse_metadata(skill_md_path)
                if meta:
                    meta["id"] = skill_id
                    self.skills_metadata.append(meta)
        print(f"技能列表 {self.skills_metadata}")
        return self.skills_metadata

    def _parse_metadata(self, filepath: str) -> Optional[Dict]:
        try:
            with open(filepath, "r", encoding="utf-8") as f:
                content = f.read()
            match = re.match(r"^---\s*\n(.*?)\n---\s*\n", content, re.DOTALL)
            if match:
                meta = yaml.safe_load(match.group(1))
                return meta
        except Exception as e:
            print(f"[Skill] 解析元数据失败 {filepath}: {e}")
        return None

    def get_skill_content(self, skill_id: str) -> str:
        if skill_id in self.skill_contents:
            return self.skill_contents[skill_id]

        # 根据 id 构造路径：skills_dir/<skill_id>/SKILL.md
        skill_path = os.path.join(self.skills_dir, skill_id, "SKILL.md")
        if not os.path.exists(skill_path):
            return f"技能 {skill_id} 不存在"

        try:
            with open(skill_path, "r", encoding="utf-8") as f:
                raw = f.read()
            # 去掉 YAML front matter，只返回正文内容
            body = self._strip_front_matter(raw)
            self.skill_contents[skill_id] = body
            return body
        except Exception as e:
            return f"读取技能文件失败: {e}"

    @staticmethod
    def _strip_front_matter(content: str) -> str:
        """去掉 YAML front matter (--- ... ---)，返回 body 部分"""
        if content.startswith("---"):
            parts = content.split("---", 2)
            if len(parts) >= 3:
                return parts[2].lstrip("\n\r")
        return content

# 全局单例
_skill_loader = SkillLoader()