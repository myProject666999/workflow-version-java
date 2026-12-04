# workflow-version-java

JDK 21 / Maven 单模块 Java 工程（仅依赖 JDK 与 JUnit 5），实现多版本流程定义的发布、
实例固定版本推进，以及带可检查报告与乐观修订号的版本迁移规则。

## 构建与测试

```bash
mvn clean test      # 运行全部 49 个 JUnit 5 测试
mvn package         # 产出 target/workflow-version-java-1.0-SNAPSHOT.jar
```

构建要求 `JAVA_HOME` 指向 JDK 21（`maven.compiler.release=21`）。

## 包与核心类型（`example.workflow`）

| 类型 | 职责 |
| --- | --- |
| `StepDefinition` | 步骤：`id`（编号，字符串）、`type`（类型字符串）、`outputShape`（输出形状字符串）、`optional`（是否可选）、`predecessors`（前驱编号列表） |
| `FlowDefinition` | 流程定义：`version` + 一组步骤；构造时校验编号唯一、前驱引用存在、图无环 |
| `Registry` | 内存注册表：`publish` / `start` / `getInstance` / `completeStep` / `checkMigration` / `migrate` |
| `InstanceState` | 实例不可变快照：编号、固定版本、已完成/活动/被跳过集合、修订号 |
| `MigrationReport` | 迁移报告：阻断项列表，或 `skipSteps / backfillSteps / lateSteps / downgradedSteps / activeAfterMigration` 五个按编号排序的列表 |
| `BlockingItem` | 阻断项 `(category, stepId)`，类别常量 `active_step_removed`、`active_step_type_changed`、`output_shape_changed` |
| `UnknownInstanceException` / `StepNotActiveException` / `PlanStaleException` / `MigrationRejectedException` | 四类业务异常；版本序列、目标版本等参数错误抛 `IllegalArgumentException`；无已发布版本时 `start` 抛 `IllegalStateException` |

## 关键规则落地

- **发布**：首个版本必须为 1，之后每次恰好 +1，否则 `IllegalArgumentException`；
  未知前驱、环、重复编号在 `FlowDefinition` 构造（即发布入参构建）时拒绝。
- **固定版本**：`start` 把实例固定在当时最新版本，根步骤（无前驱）进入活动集合，修订号从 0 开始；
  之后发布新版本不影响既有实例，`completeStep` 始终按实例固定版本的边推进。
- **完成步骤**：仅活动步骤可完成，否则 `StepNotActiveException`；完成后，满足
  “未完成、未跳过、非活动且所有前驱已完成或跳过”的直接后继变为活动；每次状态变化修订号 +1。
- **检查迁移**（`checkMigration`，纯函数、不改状态、不改修订号、重复调用相等）：
  1. 目标版本必须已发布且严格大于固定版本，否则 `IllegalArgumentException`；
  2. 阻断项三类：活动步骤目标中缺失（`active_step_removed`）、活动步骤类型不同
     （`active_step_type_changed`）、已完成步骤输出形状不同且在目标中存在尚未完成的直接后继
     （`output_shape_changed`，后继按目标定义查找；全部后继已完成/跳过则不阻断；
     已完成步骤在目标中被删除不阻断）；
  3. 有阻断时报告只含阻断项，按类别 UTF-8 字节序、同类按步骤编号排序；
  4. 无阻断时产出计划：回填闭包（新增、未完成、且有直接后继属于原活动步骤或回填集合，
     反复推演）→ 按拓扑层（同层按编号）分类，可选且前驱均已完成/跳过者进跳过列表，
     其余进回填列表 → 迟到闭包（不在回填集、有后继、所有后继已完成或同属迟到的新增步骤）
     进迟到列表 → 原活动步骤在目标中仍有未完成/未跳过前驱者进降级列表
     （本次跳过/迟到列表按已跳过计）→ 按公式计算迁移后活动集合。
- **执行迁移**（`migrate(id, targetVersion, expectedRevision)`）：
  修订号不符先抛 `PlanStaleException`（优先于阻断拒绝），实例不变；报告有阻断抛
  `MigrationRejectedException`，实例不变；否则在实例锁内原子应用：固定版本改为目标版本，
  跳过/迟到步骤记入被跳过集合，活动集合替换为计划结果，修订号 +1。四个计划列表全空也是
  有效计划，此时仅改固定版本，修订号照样 +1。
- **并发**：每个实例一把 `ReentrantLock`，修订号检查—规划—提交在同一临界区。
  `completeStep(c)` 与迁 v2 交错时只有两种合法结果：先完成 c 则迁移因修订号过期被拒；
  先迁移则 c 被降级、`completeStep(c)` 抛 `StepNotActiveException`——c 不会既完成又降级。
  同一修订号的两次迁移（v2/v7）并行时先提交者成功，另一个抛 `PlanStaleException`。

## 验收数据与测试

- `src/test/java/example/workflow/AcceptanceFixtures.java` 按题面原样构造版本 1–12
  （v1 链 a→b→c→d；v2/v3 插入可选/必选 x；v4 改 c 类型；v5 删 b 改 c 前驱；
  v6 改 a 形状；v7–v10 插入 x1/x2 及可选组合；v11 新增 y 并把 d 前驱改为 c、y；
  v12 改 a 类型），并构造实例甲（a、b 完成，c 活动）、乙（a 完成，b 活动）、
  丙（a、b、c 完成，d 活动）。
- `AcceptanceScenariosTest`（25 个）逐条断言题面全部预期：甲迁 v2–v12 的每个列表与
  迁移后活动集、乙/丙的阻断与迟到/回填、甲 v3→v10 链式迁移与直接迁 v10 同结果（x2）、
  甲 v2→v7 第二次阻断 `active_step_removed(x)`、甲 v4 被拒后 `completeStep(c)` 照常成功、
  修订号过期优先、报告纯函数与不可变。
- `RegistryLifecycleTest`（13 个）覆盖发布序列、图校验、无版本启动、未知实例、
  目标版本校验、版本固定隔离与非活动完成异常。
- `ReportOrderingTest`（6 个）覆盖阻断排序（含经 Registry 的三类同框矩阵）、
  形状阻断的后继条件、计划列表按编号排序与拓扑级联激活。
- `ConcurrencyTest`（5 个）含两个确定性序列化交错顺序，以及 64 轮
  `completeStep` vs `migrate`、32 轮同修订号双迁移的栅栏并发试验，逐轮断言两种合法结果
  与不变量，无 flaky 断言（不要求特定调度顺序出现）。
