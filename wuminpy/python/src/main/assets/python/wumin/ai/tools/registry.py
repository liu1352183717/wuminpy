def make_tools(config: dict) -> list:
    tools = []
    if config.get("enable_code_gen", True):
        tools.extend([
            {
                "type": "function",
                "function": {
                    "name": "create_file",
                    "description": "在设备上创建或覆盖一个文本文件（Python 脚本等）",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "file_path": {"type": "string", "description": "文件绝对路径，不指定目录时默认存入脚本目录"},
                            "content": {"type": "string", "description": "文件内容"}
                        },
                        "required": ["file_path", "content"]
                    }
                }
            },
            {
                "type": "function",
                "function": {
                    "name": "read_file",
                    "description": "读取设备上的文本文件内容",
                    "parameters": {
                        "type": "object",
                        "properties": {"file_path": {"type": "string", "description": "文件绝对路径"}},
                        "required": ["file_path"]
                    }
                }
            },
            {
                "type": "function",
                "function": {
                    "name": "list_scripts",
                    "description": "列出脚本目录下的所有 .py 文件",
                    "parameters": {"type": "object", "properties": {}}
                }
            },
            {
                "type": "function",
                "function": {
                    "name": "use_skill",
                    "description": "加载并获取指定技能的详细指导内容。当需要执行特定领域的专业任务（如Android开发、代码审查等）时，应先调用此工具获取技能说明。",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "skill_name": {
                                "type": "string",
                                "description": "技能名称（文件夹名），可通过 list_skills 工具查看所有可用技能"
                            }
                        },
                        "required": ["skill_name"]
                    }
                }
            },
            {
                "type": "function",
                "function": {
                    "name": "create_skill",
                    "description": "创建新技能 —— 在 skills/ 目录下生成 SKILL.md 文件。技能是持久化的专业知识指导，可供后续对话通过 use_skill 加载。适合保存编码规范、项目约定、常见问题解决方案等。",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "name": {"type": "string", "description": "技能名称（英文标识，如 'my-coding-rules'）"},
                            "description": {"type": "string", "description": "技能简要描述（一句话说明用途）"},
                            "content": {"type": "string", "description": "技能详细内容（Markdown 格式，包含指导步骤、代码模板等）"},
                            "version": {"type": "string", "description": "版本号，默认 1.0"}
                        },
                        "required": ["name", "content"]
                    }
                }
            },
            {
                "type": "function",
                "function": {
                    "name": "list_skills",
                    "description": "列出当前所有可用的技能及其简要描述",
                    "parameters": {"type": "object", "properties": {}}
                }
            },
            {
                "type": "function",
                "function": {
                    "name": "search_content",
                    "description": "在目录中递归搜索文件内容（类似 grep -rn）。支持正则表达式，返回匹配行和位置。自动跳过 node_modules/.git/build 等目录。",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "pattern": {"type": "string", "description": "搜索文本或正则表达式"},
                            "path": {"type": "string", "description": "搜索根目录，默认 /sdcard/pyscripts"},
                            "glob": {"type": "string", "description": "文件名过滤，如 '*.py'"},
                            "context": {"type": "integer", "description": "上下文行数", "default": 0},
                            "case_sensitive": {"type": "boolean", "description": "区分大小写", "default": False}
                        },
                        "required": ["pattern"]
                    }
                }
            },
            {
                "type": "function",
                "function": {
                    "name": "search_files",
                    "description": "按文件名模式搜索文件。支持子字符串或 glob 匹配，不区分大小写。",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "pattern": {"type": "string", "description": "文件名模式，如 'MainActivity' 或 '*.java'"},
                            "path": {"type": "string", "description": "搜索根目录，默认 /sdcard/pyscripts"}
                        },
                        "required": ["pattern"]
                    }
                }
            },
            {
                "type": "function",
                "function": {
                    "name": "glob",
                    "description": "使用 glob 模式匹配文件路径，支持 ** 递归通配符。如 'src/**/*.kt' 匹配所有 Kotlin 文件。",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "pattern": {"type": "string", "description": "Glob 模式"},
                            "path": {"type": "string", "description": "搜索根目录，默认 /sdcard/pyscripts"}
                        },
                        "required": ["pattern"]
                    }
                }
            },
            {
                "type": "function",
                "function": {
                    "name": "directory_tree",
                    "description": "递归列出目录结构树，max_depth 控制深度（默认 2，最大 5）。适合快速了解项目文件组织。",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "path": {"type": "string", "description": "目录路径，默认 /sdcard/pyscripts"},
                            "max_depth": {"type": "integer", "description": "最大递归深度", "default": 2}
                        }
                    }
                }
            },
            {
                "type": "function",
                "function": {
                    "name": "list_directory",
                    "description": "列出目录中的文件和子目录（单层，不递归），目录名后缀 /。",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "path": {"type": "string", "description": "目录路径，默认 /sdcard/pyscripts"}
                        }
                    }
                }
            }
        ])

    if config.get("enable_execute_script", True):
        tools.append({
            "type": "function",
            "function": {
                "name": "execute_script",
                "description": "让主进程执行一个 Python 脚本文件",
                "parameters": {
                    "type": "object",
                    "properties": {"file_path": {"type": "string", "description": "要执行的脚本路径"}},
                    "required": ["file_path"]
                }
            }
        })

    if config.get("enable_read_log", True):
        tools.append({
            "type": "function",
            "function": {
                "name": "read_logs",
                "description": "读取应用最近的运行日志，用于分析错误",
                "parameters": {
                    "type": "object",
                    "properties": {"limit": {"type": "integer", "description": "最多读取几条日志，默认 30", "default": 30}}
                }
            }
        })

    # 终端命令执行（受 enable_code_gen 控制）
    if config.get("enable_code_gen", True):
        tools.append({
            "type": "function",
            "function": {
                "name": "execute_command",
                "description": "在 Android shell 中执行命令，返回 stdout/stderr 和 exit code。超时默认 30s，最长 120s。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "command": {"type": "string", "description": "要执行的 shell 命令"},
                        "timeout_ms": {"type": "integer", "description": "超时毫秒数，默认 30000", "default": 30000}
                    },
                    "required": ["command"]
                }
            }
        })

    if config.get("enable_open_app", True):
        tools.append({
            "type": "function",
            "function": {
                "name": "open_app",
                "description": "通过包名打开设备上的应用（微信=com.tencent.mm, QQ=com.tencent.mobileqq, 淘宝=com.taobao.taobao, 抖音=com.ss.android.ugc.aweme, 设置=com.android.settings）",
                "parameters": {
                    "type": "object",
                    "properties": {"package_name": {"type": "string", "description": "目标应用的包名"}},
                    "required": ["package_name"]
                }
            }
        })

    # Web 搜索（始终可用）
    tools.append({
        "type": "function",
        "function": {
            "name": "web_search",
            "description": "在互联网上搜索信息，返回标题、URL 和摘要。适合查询实时信息、技术文档、新闻等。",
            "parameters": {
                "type": "object",
                "properties": {
                    "query": {"type": "string", "description": "搜索关键词"},
                    "max_results": {"type": "integer", "description": "最大结果数，默认 8", "default": 8}
                },
                "required": ["query"]
            }
        }
    })
    tools.append({
        "type": "function",
        "function": {
            "name": "web_fetch",
            "description": "下载网页并提取纯文本内容（去除 HTML 标签和脚本）。适合读取搜索结果中的网页详情。",
            "parameters": {
                "type": "object",
                "properties": {
                    "url": {"type": "string", "description": "网页 URL (http:// 或 https://)"}
                },
                "required": ["url"]
            }
        }
    })

    # 持久记忆（始终可用）
    tools.extend([
        {
            "type": "function",
            "function": {
                "name": "remember",
                "description": "保存持久记忆（跨对话保留）。支持优先级/作用域/标签。用于记住用户偏好、项目信息等。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "key": {"type": "string", "description": "记忆唯一标识"},
                        "content": {"type": "string", "description": "要记住的内容"},
                        "category": {"type": "string", "description": "分类标签", "default": "general"},
                        "priority": {"type": "string", "description": "优先级: low/medium/high。high 会注入 System Prompt", "enum": ["low", "medium", "high"]},
                        "scope": {"type": "string", "description": "作用域: global(全局)/project(当前项目)", "enum": ["global", "project"]},
                        "expires": {"type": "string", "description": "过期策略: project_end(项目结束)/null(永不过期)", "enum": ["project_end"]},
                        "tags": {"type": "string", "description": "逗号分隔的标签，如 'ui,theme,preference'"}
                    },
                    "required": ["key", "content"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "recall",
                "description": "读取一条之前保存的记忆。",
                "parameters": {
                    "type": "object",
                    "properties": {"key": {"type": "string", "description": "记忆标识"}},
                    "required": ["key"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "forget",
                "description": "删除一条保存的记忆。",
                "parameters": {
                    "type": "object",
                    "properties": {"key": {"type": "string", "description": "要删除的记忆标识"}},
                    "required": ["key"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "list_memories",
                "description": "列出所有已保存的记忆，默认合并键值记忆和向量记忆；可按分类过滤。tag 过滤仅适用于键值记忆。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "category": {"type": "string", "description": "分类过滤，留空列出全部", "default": ""},
                        "tag": {"type": "string", "description": "标签过滤，仅查询键值记忆", "default": ""}
                    }
                }
            }
        },
    ])

    # 工具管理（始终可用，便于用户和 AI 管理工具生态）
    tools.extend([
        {
            "type": "function",
            "function": {
                "name": "list_tools",
                "description": "列出当前 AI 可用的所有工具（包括预置工具和用户自建工具）",
                "parameters": {"type": "object", "properties": {}}
            }
        },
        {
            "type": "function",
            "function": {
                "name": "reload_tools",
                "description": "重新加载动态工具目录，使新添加或修改的工具立即生效",
                "parameters": {"type": "object", "properties": {}}
            }
        },
    ])

    tools.append({
        "type": "function",
        "function": {
            "name": "python_eval",
            "description": "在 Agent 进程内执行简单的 Python 表达式或语句，返回结果字符串（仅用于计算和数据处理，不能访问 UI）",
            "parameters": {
                "type": "object",
                "properties": {"code": {"type": "string", "description": "要执行的 Python 代码"}},
                "required": ["code"]
            }
        }
    })

    # 子代理（始终可用）
    tools.append({
        "type": "function",
        "function": {
            "name": "subagent",
            "description": "派生只读子代理执行调查任务（代码探索/搜索/分析），不能修改文件。",
            "parameters": {
                "type": "object",
                "properties": {
                    "task": {"type": "string", "description": "子代理调查任务描述"},
                    "parallel_tasks": {"type": "string", "description": "JSON 数组格式的并行任务列表（可选）"}
                },
                "required": ["task"]
            }
        }
    })

    # ── Plan 审批系统（始终可用） ─────────────────────────────
    tools.extend([
        {
            "type": "function",
            "function": {
                "name": "submit_plan",
                "description": "提交多步骤执行计划供审批（多文件重构/架构变更等高风险操作），暂停等待 approve/refine/cancel。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "plan": {"type": "string", "description": "Markdown 格式的计划正文，包含目标、文件级变更说明、风险分析"},
                        "steps": {"type": "string", "description": "JSON 数组格式的结构化步骤，每项含 id/title/action/risk(低low中med高high)/targets/acceptance/verification"},
                        "summary": {"type": "string", "description": "可选 ~80 字符计划标题，显示在审批界面"}
                    },
                    "required": ["plan"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "revise_plan",
                "description": "修改当前计划的剩余步骤（已完成的步骤保持不变）。当执行中发现需要调整方向时使用。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "reason": {"type": "string", "description": "修改原因（一句话）"},
                        "remaining_steps": {"type": "string", "description": "JSON 数组格式的新剩余步骤"},
                        "summary": {"type": "string", "description": "可选，更新后的计划标题"}
                    },
                    "required": ["reason", "remaining_steps"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "mark_step_complete",
                "description": "标记一个计划步骤为已完成。每完成一步必须调用此工具。完成后自动显示下一步指令。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "step_id": {"type": "string", "description": "步骤 ID（来自 submit_plan 中定义的 steps[].id）"},
                        "result": {"type": "string", "description": "该步骤的结果摘要"},
                        "notes": {"type": "string", "description": "可选，意外发现、修改的假设、后续注意事项"}
                    },
                    "required": ["step_id", "result"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "get_plan_status",
                "description": "查看当前执行计划的状态和各步骤进度",
                "parameters": {"type": "object", "properties": {}}
            }
        },
    ])

    # ── Todo 跟踪（始终可用） ─────────────────────────────────
    tools.append({
        "type": "function",
        "function": {
            "name": "todo_write",
            "description": "管理会话任务列表。三状态: pending/in_progress/completed，同一时间仅一个 in_progress。每次调用替换整个列表。",
            "parameters": {
                "type": "object",
                "properties": {
                    "todos": {"type": "string", "description": "JSON 数组，每项含 content(任务描述)/status(pending|in_progress|completed)/activeForm(进行中时的动名词形式)。如: [{\"content\":\"添加登录测试\",\"status\":\"in_progress\",\"activeForm\":\"正在添加登录测试\"}]。传 [] 清空列表。"}
                },
                "required": ["todos"]
            }
        }
    })

    # ── 分支选择（始终可用） ─────────────────────────────────
    tools.append({
        "type": "function",
        "function": {
            "name": "ask_choice",
            "description": "当需要用户在多个选项中做出选择时使用。会暂停执行并弹出选择器，用户选择后继续。不要用文本列举选项替代此工具。",
            "parameters": {
                "type": "object",
                "properties": {
                    "question": {"type": "string", "description": "一句话问题"},
                    "options": {"type": "string", "description": "JSON 数组，每项含 id(稳定标识)/title(一行标签)/summary(可选副标题)。如: [{\"id\":\"A\",\"title\":\"方案A: 全局重构\",\"summary\":\"更彻底但耗时长\"}]"},
                    "allow_custom": {"type": "boolean", "description": "是否允许用户输入自定义答案", "default": False}
                },
                "required": ["question", "options"]
            }
        }
    })

    # ── 精确编辑（始终可用） ─────────────────────────────────
    tools.extend([
        {
            "type": "function",
            "function": {
                "name": "edit_file",
                "description": "对现有文件进行精确的 SEARCH/REPLACE 编辑。search 文本必须在文件中唯一出现（含空白），否则拒绝修改。创建新文件请使用 create_file。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "path": {"type": "string", "description": "要编辑的文件路径"},
                        "search": {"type": "string", "description": "要查找并替换的精确文本（必须在文件中唯一）"},
                        "replace": {"type": "string", "description": "替换后的新文本"}
                    },
                    "required": ["path", "search", "replace"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "multi_edit",
                "description": "跨文件批量 SEARCH/REPLACE。先验证后写入（原子性），任一失败则全部不写。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "edits": {"type": "string", "description": "JSON 数组，每项含 path/search/replace。如: [{\"path\":\"a.java\",\"search\":\"foo\",\"replace\":\"bar\"},{\"path\":\"b.java\",\"search\":\"foo\",\"replace\":\"bar\"}]"}
                    },
                    "required": ["edits"]
                }
            }
        },
    ])

    # ── MCP 管理工具（始终可用） ─────────────────────────────
    tools.extend([
        {
            "type": "function",
            "function": {
                "name": "mcp_list_servers",
                "description": "列出所有已配置的 MCP Server 及其连接状态和可用工具数",
                "parameters": {"type": "object", "properties": {}}
            }
        },
        {
            "type": "function",
            "function": {
                "name": "mcp_connect",
                "description": "连接指定的 MCP Server 或连接所有已启用的 Server。连接后其工具自动注册为 AI 可用工具（以 mcp__<server>__<tool> 命名）。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "server_name": {"type": "string", "description": "Server 名称，留空则连接全部"}
                    }
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "mcp_disconnect",
                "description": "断开指定的 MCP Server 连接",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "server_name": {"type": "string", "description": "Server 名称，留空则断开全部"}
                    }
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "mcp_add_server",
                "description": "添加一个新的 MCP Server 配置。stdio 类型需提供 name/command/args；sse 类型可只提供 ip/host，或提供完整 url。裸 IP 会自动补全为 http://<ip>:3000/sse。添加后默认启用，需调用 mcp_connect 连接。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "name": {"type": "string", "description": "Server 名称（唯一标识，sse 可省略自动生成）"},
                        "transport": {"type": "string", "description": "传输类型: stdio 或 sse"},
                        "command": {"type": "string", "description": "stdio 模式: 启动命令（如 npx）"},
                        "args": {"type": "string", "description": "stdio 模式: JSON 数组格式的命令参数"},
                        "ip": {"type": "string", "description": "sse 模式: MCP 网关 IP 或主机名，如 192.168.1.100"},
                        "host": {"type": "string", "description": "sse 模式: MCP 网关主机名，和 ip 二选一"},
                        "url": {"type": "string", "description": "sse 模式: 完整 SSE 端点 URL，如 http://192.168.1.100:3000/sse"},
                        "headers": {"type": "string", "description": "sse 模式: JSON 对象格式的额外请求头（可选）"}
                    },
                    "required": ["transport"]
                }
            }
        },
    ])

    # ── 代码审查工具（始终可用） ─────────────────────────────
    tools.extend([
        {
            "type": "function",
            "function": {
                "name": "review",
                "description": "审查当前 Git 工作区的代码变更（正确性、安全性、性能、可维护性、测试覆盖）。基于 git diff + LLM 分析，返回结构化审查报告。也可对纯代码片段进行审查。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "task": {"type": "string", "description": "审查重点（可选），如 '关注认证逻辑'"},
                        "code": {"type": "string", "description": "要审查的代码文本（可选，留空则审查 git diff）"},
                        "language": {"type": "string", "description": "代码语言（code 参数存在时有效）"},
                        "repo_path": {"type": "string", "description": "Git 仓库路径（审查 diff 时有效）"},
                        "file_path": {"type": "string", "description": "限定审查文件路径（审查 diff 时有效）"}
                    }
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "security_review",
                "description": "对代码变更进行安全专项审查，标记注入/认证/密钥/反序列化/路径穿越/加密等问题，按严重程度排序并给出修复方案。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "task": {"type": "string", "description": "审查重点（可选），如 '关注 token 处理'"},
                        "code": {"type": "string", "description": "要审查的代码文本（可选，留空则审查 git diff）"},
                        "language": {"type": "string", "description": "代码语言（code 参数存在时有效）"},
                        "repo_path": {"type": "string", "description": "Git 仓库路径"},
                        "file_path": {"type": "string", "description": "限定审查文件路径"}
                    }
                }
            }
        },
    ])

    # ── 增强文件探索工具 ─────────────────────────────────────
    tools.append({
        "type": "function",
        "function": {
            "name": "get_file_info",
            "description": "获取文件的元信息：大小、修改时间、行数（文本文件）。不读取内容，用于判断文件是否需要分段读取。",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "文件路径"}
                },
                "required": ["path"]
            }
        }
    })

    # ── 代码符号查找 ─────────────────────────────────────────
    if config.get("enable_code_gen", True):
        tools.append({
            "type": "function",
            "function": {
                "name": "find_definition",
                "description": "在代码库中搜索符号（函数/类/变量）的定义位置，返回文件路径+行号+上下文。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "name": {"type": "string", "description": "要查找的符号名，如 'PluginManager'、'call_plugin'"},
                        "path": {"type": "string", "description": "搜索根目录（不指定则搜索项目根目录）"},
                        "file_pattern": {"type": "string", "description": "限定文件类型，如 '*.java' 或 '*.py'"}
                    },
                    "required": ["name"]
                }
            }
        })

    # ── 智能记忆（向量检索 + 知识库） ─────────────────────────
    if config.get("enable_code_gen", True):
        tools.append({
            "type": "function",
            "function": {
                "name": "smart_remember",
                "description": "保存智能记忆。优先使用远程语义嵌入写入本地向量数据库；嵌入 API 不可用时自动使用本地轻量向量，仍然可离线检索。适合存储代码片段、错误方案、用户偏好等。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "content": {"type": "string", "description": "要记忆的内容"},
                        "category": {"type": "string", "description": "分类: code/error/preference/note", "default": "note"},
                        "tags": {"type": "string", "description": "逗号分隔标签，如 'ui,bug,crash'"},
                        "summary": {"type": "string", "description": "可选摘要（不指定则自动截取前200字）"}
                    },
                    "required": ["content"]
                }
            }
        })
        tools.append({
            "type": "function",
            "function": {
                "name": "smart_recall",
                "description": "搜索本地知识库，返回与查询最相关的记忆条目。有嵌入配置时使用远程语义向量；没有嵌入配置时自动使用本地轻量向量，最后才降级为关键词召回。适合查找'之前那个XX问题怎么解决的'等模糊回忆。",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "query": {"type": "string", "description": "搜索查询文本"},
                        "category": {"type": "string", "description": "分类过滤，留空搜索全部"},
                        "top_k": {"type": "integer", "description": "返回条数", "default": 5}
                    },
                    "required": ["query"]
                }
            }
        })

    return tools
