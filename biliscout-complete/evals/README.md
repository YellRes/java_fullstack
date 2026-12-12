# BiliScout Evals V1.1

从 `biliscout-complete` 运行，或在 IDE 中运行 `EvalFlowTest.evaluate`。工作目录应当包含 pom.xml 和 evals。所有入口都在测试源码中，使用 Java 21 和项目现有依赖。

```sh
# 全量离线回放和评分器自测
sh mvnw -q test -Dtest=EvalFlowTest,BusinessEvaluatorTest

# 仅真实材料，或只看一个案例
sh mvnw -q test -Dtest=EvalFlowTest -Deval.group=real
sh mvnw -q test -Dtest=EvalFlowTest -Deval.case=budget-hard-cap

# 严格验收，任何 FAIL 都会使 Maven 失败
sh mvnw -q test -Dtest=EvalFlowTest -Deval.strict=true
```

报告写入本地 `data/evals/<UTC时间>-<模式>.json`，该目录已被 Git 忽略。每次运行保留独立文件。查看 `cases[].errors` 定位具体产品和失败原因。总通过率分母为 PASS + FAIL。ERROR 表示运行或输入异常，SKIPPED 表示未提供对应文件，两者都会让本次测试失败。指标分母为零时输出 null。

## 回放范围

`offline-replay` 运行真实 ResearchPipeline。搜索、采集、模型回复、存储和向量服务使用本地替身，不读凭据、不请求模型、不写业务数据库。该模式适合验证 Java 过滤、证据核验、来源去重和排名规则。它无法评价实际模型的抽取质量、提示词变化、实时检索效果或生成文本的语义正确性。

常规 Maven 测试会容许首次回放已发现的四组具体错误，报告仍记 FAIL 并纳入指标。评估入口的 `newFailure` 只匹配案例 ID 和已知的具体错误，新增错误仍会中断构建。修复业务问题后同步删除相应记录。发布前使用严格模式。

- `budget-upper`、`budget-most`、`budget-higher` 模拟模型没标出超预算。核验层放过了 599 元的 K98。
- `accessory-price` 使用同一份材料，模型误选 299 元配件价格。核验层仍给出排名。

## 数据和标注

- `fixtures/` 只存候选视频与原文。每条视频一段字幕或一组评论，证据 ID 按生产格式生成，分别为 `<视频ID>-1` 和 `<视频ID>-c-<从1开始的编号>`。
- `replays/` 存模拟回复。`extract` 把一条材料作为正向反馈回放，`mentions` 只提取名称，`review` 保存候选的投票与价格判断。模型回复、原始材料和评估标签分别维护。模拟回复不代表历史模型实际输出。
- `datasets/` 的每个文件可以为同一材料配置多个问题。案例 ID 全局唯一。`facts` 的键是必须展示的全部产品型号，按原样匹配。`mustRank` 是应参与排名的完整集合，其余型号仅展示。只有 `score` 非空才参与排名，与前端一致。仅检查集合，不检查名次先后。
- `feedback` 把有效来源 ID 映射到支持需求的关键原话。每个上榜产品至少需要两个独立反馈来源，同一视频算一个，一条评论算一个。评估从报告理由重新核对，忽略自报的来源数。不同属性要求应单独标注。
- `budget` 是以元为单位的硬上限。通过标注的 `price`、`priceEvidence`、报告来源和 `evidenceNote` 中的金额一起核验，允许等于预算。当前仅支持整数元标注，价格说明格式随生产代码变化时需调整解析。
- `ads` 是必须剔除的广告视频 ID。广告剔除与评论风险提示分开计算，后者只检查引用。标题披露广告的样本用于验证规则，无法推断隐性广告识别能力。
- `real` 使用历史搜索 #74 的 [泡面字幕](https://www.bilibili.com/video/BV1Qi4y1k7R3/) 和 #78 的 [装机字幕](https://www.bilibili.com/video/BV1kFeh6VEGQ/?t=32) 的短摘录。泡面案例拼接两条名称摘录，原始时间未保留。装机案例只验证型号提及，不要求完整配置和价格。两例均非完整历史报告复现。其余案例由人工构造，`regression` 用于复现已发现的问题或守住已知的业务边界。

## 指标口径

推荐准确率、召回率、F1、提及召回率和广告准确率、召回率按所有已评分案例累计命中数与分母后计算。证据覆盖率是上榜产品中具备两份有效反馈和必要价格证据的比例，价格超预算另判。预算合规率按有预算的案例计算，无推荐也能满足预算，因此须结合召回率和错误拒答率阅读。

正确拒答率只看预期空榜的推荐题，错误拒答率只看应有推荐的题，均统计实际空榜比例。`mentionOnly` 的信息题不参与拒答指标。以上指标不替代硬规则，任一违反都会记 FAIL。

## 导入同一批固定材料生成的报告

```sh
sh mvnw -q test -Dtest=EvalFlowTest -Deval.reports=data/candidates -Deval.case=budget-hard-cap
```

在 `data/candidates/budget-hard-cap.json` 放入 ResearchData.Report 序列化的完整 JSON 或对应接口的成功响应。省略 `eval.case` 时按选中的每个案例 ID 读取同名文件。导入模式始终严格。输入必须使用该案例的问题、同一份固定证据和相同来源 ID。程序无法从 Report 验证问题本身，请勿直接混入实时搜索报告。
