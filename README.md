# 简历特工 · Resume Agent

> **投一百份石沉大海？可能不是你不够强，是简历没过 HR 那 6 秒。**

把 ChatGPT 式对话、联网扒 JD、初筛向改写、在线编辑预览、原文 Diff、一键导出 PDF……打成一个 Agent。  
不是又一个「填表生成简历」玩具——它盯的是 **ATS / HR 初筛** 那一关。

<p align="center">
  <img alt="Java" src="https://img.shields.io/badge/Java-17-orange?style=flat-square" />
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring%20Boot-3.3-brightgreen?style=flat-square" />
  <img alt="Spring AI" src="https://img.shields.io/badge/Spring%20AI-1.0-blue?style=flat-square" />
  <img alt="React" src="https://img.shields.io/badge/React-18-61dafb?style=flat-square" />
  <img alt="License" src="https://img.shields.io/badge/license-MIT-lightgrey?style=flat-square" />
</p>

---

## 为什么是它

| 痛点 | 简历特工怎么干 |
|------|----------------|
| 简历写了，HR 3 秒划走 | 按初筛视角对齐关键词、意向、量化成果 |
| 不知道大厂要什么 | 自主联网搜 Boss / 智联等最新 JD |
| AI 乱编经历 | **事实红线**：只润色，不篡改；可对照原文 Diff |
| 改完看不出效果 | **边改边预览**，导出即所得 |
| 版式不顺眼 | 支持原版式 / 经典 / 现代 / 紧凑，可上传版式参考 |

一句话：**对话驱动的求职 Agent，帮你把「能投」变成「能过筛」。**

---

## 能力速览

- **ChatGPT 风对话** — 拖简历进来就聊，少追问、多动手  
- **智能解析** — PDF / DOC / DOCX / TXT，修复 PDF 断行碎句  
- **联网对标 JD** — 抓不到真 JD 会老实告诉你，不装懂  
- **初筛向改写** — 关键词对齐、相关项目前置、量化表述  
- **在线编辑工作台** — 左编辑 / 右实时预览 / 对照原文 Diff  
- **一键导出** — PDF · Markdown · Word（`.doc`）  
- **流式回复** — SSE 逐字输出 + 工具进度状态  

---

## 30 秒开跑

```bash
git clone https://github.com/<your-name>/resume-agent.git
cd resume-agent
cp .env.example .env
# 编辑 .env，填入 LLM_API_KEY（推荐 Kimi / 任意 OpenAI 兼容接口）

./run.sh
# 打开 http://localhost:8080
```

首次发布到 GitHub（本机已 `git init` 且完成首提交时）：

```bash
# 安装 GitHub CLI 后登录
brew install gh && gh auth login
gh repo create resume-agent --public --source=. --remote=origin --push
```

> 需要本机 Java 17+、Maven、Node 20（或使用项目 `./run.sh` 加载的本地工具链）。

手动构建前端：

```bash
cd frontend && npm install && npm run build && cd ..
```

---

## 配置（敏感信息放 `.env`）

```bash
cp .env.example .env
```

| 变量 | 说明 |
|------|------|
| `LLM_API_KEY` | **必填**，你的大模型 Key |
| `LLM_BASE_URL` | 如 `https://api.moonshot.cn`（不要带 `/v1`） |
| `LLM_MODEL` | 如 `kimi-k2.7-code-highspeed` / `gpt-4o-mini` |
| `TAVILY_API_KEY` | 可选，增强搜索；不配也能用 |

**兼容**：Kimi · OpenAI · DeepSeek · 通义兼容模式 · Ollama …

改模型后热加载：

```bash
curl -X POST http://localhost:8080/api/config/llm/reload
```

---

## 用法

1. 打开页面，把简历拖进对话框  
2. 说目标公司 / 岗位，或直接「优化并导出」  
3. 点 **编辑简历**：边改边预览，切 **对照原文** 看改了啥  
4. 右上角导出 PDF / MD / Word  

内容红线：**公司、项目、数字不编造**；只允许润色、排序、关键词对齐。

---

## 架构一览

```
浏览器 (React)
    │  SSE / REST
    ▼
Spring Boot API  ──► Resume Agent (Tools + Orchestrator)
    │                      │
    ├─ 解析 / Diff / 导出   ├─ 联网搜 JD
    └─ PDFBox 渲染         └─ LLM（OpenAI 兼容）
```

核心目录：

```
resume-agent/
├── frontend/                 # React UI（编辑工作台 + 对话）
├── src/main/java/...         # Agent / Tools / API / 导出
├── src/main/resources/
│   ├── prompts/              # System prompt
│   └── static/               # 前端构建产物
├── .env.example              # 配置模板（无密钥）
└── run.sh                    # 一键启动
```

---

## API 速查

| 方法 | 路径 | 说明 |
|------|------|------|
| `POST` | `/api/sessions` | 创建会话 |
| `POST` | `/api/sessions/{id}/upload` | 上传简历 / 版式模板 |
| `POST` | `/api/sessions/{id}/chat/stream` | SSE 流式对话 |
| `PUT`  | `/api/sessions/{id}/draft` | 保存在线编辑稿 |
| `POST` | `/api/sessions/{id}/preview` | 即时 HTML 预览 |
| `GET`  | `/api/sessions/{id}/diff` | 对照原文 Diff |
| `POST` | `/api/sessions/{id}/export` | 导出 pdf / md / doc |

---

## 安全说明

- **永远不要**把 `.env`、真实简历、导出 PDF 提交进仓库  
- 本仓库已默认忽略 `data/`、`logs/`、`.env`  
- 若 Key 曾泄露到聊天记录或日志，请立即在厂商控制台**轮换**

---

## License

MIT — 拿去改，去帮更多人过初筛。

---

<p align="center"><b>别让好简历死在筛选器里。</b><br/>简历特工，就绪。</p>
