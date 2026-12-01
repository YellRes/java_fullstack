# BiliScout

BiliScout 是一个本地 B 站视频调研工具。输入问题后，后台搜集视频、字幕和热评，生成附来源的报告。报告页可以继续追问。

## 快速开始

### 离线演示

已打包的 JAR 需要 Java 21。登录后可用工作台里的示例问题生成虚构报告。

```powershell
java -jar target/biliscout-0.0.1-SNAPSHOT.jar
```

打开 [http://127.0.0.1:8080](http://127.0.0.1:8080)。演示使用本地 H2 数据库 `data/biliscout-demo.mv.db`，不发 B 站或模型请求。想从源码重新构建时，准备 JDK 21 和 Node.js 22，运行 `./start-demo.ps1`。首次构建需要下载 npm 和 Maven 依赖。若 8080 已被占用，可用 `--server.port=8088` 启动 JAR。

### 账户登录

新用户在登录页选择「注册账号」，设置用户名和至少 15 个字符的密码。之后可在任何浏览器用同一组凭据登录。账户 Cookie 有效期为 7 天，退出登录会撤销当前会话。公网访问请使用 HTTPS。若实例配置了共享访问口令，访问者仍需先通过该入口。

升级会保留原有账号 ID、搜索历史、报告和追问。用户名登录阶段创建的会话会失效。管理员确认旧账号所有者身份后，在运行 MySQL 的 Compose 实例中执行以下命令生成一次性激活码。请把激活码私下发给该用户，用户可在登录页选择「激活旧账号」设置密码。激活码 24 小时内有效，重新签发会撤销上一个激活码。

```sh
python3 scripts/issue-account-activation.py '原用户名'
```

未关联账户的历史任务仍保存在数据库中。每日研究配额由整个实例共享。

### 实时采集

需要运行中的 Docker Linux 引擎和 DeepSeek API Key。复制 `.env.example` 为 `.env`，设置三个数据库密码和 `DEEPSEEK_API_KEY`。可选设置如下。

| 环境变量 | 用途 |
| --- | --- |
| `BILIBILI_SESSDATA` | 自己的 B 站会话。匿名可见性取决于 B 站接口和视频字幕授权。 |
| `EMBEDDING_API_KEY` | 开启向量检索。默认使用百炼 `text-embedding-v4` 的 512 维向量。 |
| `EMBEDDING_BASE_URL` | 按账号所在区域使用百炼工作空间的 OpenAI 兼容地址。 |
| `SCOUT_DAILY_LIMIT` | 以北京时间计的每日研究配额，默认 5。 |
| `SCOUT_RECENT_DAYS` | 请求未指定发布时间范围时的默认天数，默认 0（不限时间）。网页可为每次研究选择不限时间或最近 6 个月。 |
| `BILISCOUT_PORT` | 宿主机的本地访问端口，默认 8080。 |

```powershell
Copy-Item .env.example .env
# 填写 .env 后运行
./start-live.ps1
docker compose logs -f app
```

Docker Compose 只在宿主机的回环地址发布应用端口。MySQL 和 PostgreSQL 使用持久卷。新库自动建表。如果刻意复用已执行原项目 `001–003` 的数据库，首次启动前先执行 `sql/004_research.sql`，完成旧任务表迁移。应用按单实例设计。

## 数据流

```text
Vue 3 ── API / SSE ── Spring Boot
                          ├── B 站低频采集 → MySQL 视频、字幕、热评
                          ├── DeepSeek → 观点与广告判定 → MySQL / Redis
                          └── 报告与追问 → 引用关联 → MySQL / pgvector
```

- 每次最多研究 30 个去重后的视频。B 站访问间隔 1–3 秒，遇平台限制暂停采集。字幕取首个分 P，每个视频最多采集三页热评并按评论 ID 去重。没有可用字幕时，每个视频最多用 40 条热评做分析。报告展示实际采集条数。
- 视频采集期间并行分析。字幕来源带时间点，只有字幕中有原文依据时才排除广告。没有可用字幕时，以热评提取网友反馈，报告标注评论并保留摘录。模型汇总失败时保留已有的带出处观点。
- 报告与引用快照事务提交。向量在报告可读后后台建索引，未配置、未建好或服务不可用时，追问自动对来源材料做关键词检索。回答按校验过出处的段落流式显示。
- MySQL 保存业务数据、缓存原件和追问记录。Redis 是热缓存。离线演示与实时数据使用独立数据库。
- 账户中的报告展示摘要和链接，请核对原视频后使用结论。B 站字幕和评论会作为分析输入发送到已配置的模型服务。

接口示例见 [api.http](api.http)。[SQL 统计](sql/analytics.sql)提供单次报告的热评排行、UP 主统计和关键词命中。[MySQL 性能脚本](sql/benchmark.sql)在独立 schema 造 1,000 万条合成评论并比较索引前后的执行计划。运行验证结果见 [验证记录](docs/verification.md)。

## 开发验证

```powershell
.\mvnw.cmd test
npm --prefix web ci
npm --prefix web run build
```

常规测试使用 H2、B 站 mock 和本地模型响应 fixture。模拟测试覆盖并发配额与去重、落库、引用过滤及 SSE 追问。真实 B 站接口的旧集成测试类按 Maven 默认命名规则排除在常规测试外。

模型接口参考 [DeepSeek Chat Completions](https://api-docs.deepseek.com/api/create-chat-completion/) 和 [百炼 OpenAI 兼容向量接口](https://www.alibabacloud.com/help/en/model-studio/embedding-interfaces-compatible-with-openai)。
