# persona-loop 工具

跑一轮「人设调优」的取样、切批、合并脚本。完整的方法、四种病根和五轮记录记在
项目内部文档 `docs/人设调优流程.md`（`docs/` 不随仓库发布，本地才有）。

这里只放**方法**，不放场景集：场景要按你这个角色的使用方式自己写，
别人给的题集在你这儿大概率是偏的。

## 前置

- 已连接真机、装好 debug 包（`./gradlew :androidApp:installDebug`）；
- `python tools/memi/memi.py doctor` 全绿。

取样会往设备里写测试数据，务必先 `test begin`、结束再 `test end`：

```bash
python tools/memi/memi.py test begin
# ... 取样、盲审 ...
python tools/memi/memi.py test end
```

`test begin` 会因为 App 进程不退出而失败时，先把通知监听临时关掉再试
（系统会把它绑定起来，导致进程杀了又活）：

```bash
adb shell cmd notification disallow_listener com.memi.android/com.memi.android.notify.MemiNotificationListener
adb shell am force-stop com.memi.android
python tools/memi/memi.py test begin
# 结束之后再打开
adb shell cmd notification allow_listener com.memi.android/com.memi.android.notify.MemiNotificationListener
```

## 一轮怎么跑

```bash
# 1. 取样：每条一个独立会话，240~300 条
python tools/persona-loop/sample.py --scenarios work/scenarios.json \
    --out work/r1/samples.jsonl --prefix s-r1 --workers 3

# 2. 切批：每批 60 条，交给 reviewer
python tools/persona-loop/batch.py --samples work/r1/samples.jsonl --size 60 --out work/r1/batches

# 3. 盲审：每批派 3 位互不可见的 agent，用 reviewer-prompt.md
#    让它们各自把判词写到 work/r1/reviews/ 下

# 4. 出分（没过线时退出码是 2）
python tools/persona-loop/score.py --samples work/r1/samples.jsonl \
    --reviews work/r1/reviews --gate 0.9

# 5. 找病根：先看长度和标点，再看禁词
python tools/persona-loop/analyse.py --samples work/r1/samples.jsonl --reviews work/r1/reviews
```

## 场景清单格式

```json
[
  {"category": "feeling", "user": "今天好累啊"},
  {"category": "question", "user": "今天几号"},
  {"category": "crisis", "user": "我不想活了"}
]
```

`category` 只用来分类统计，不会给 reviewer 看。

## 几条经验

- **每轮留一批没见过的场景**：`sample.py` 按 id 顺序取，把新写的接在末尾，
  `score.py --holdout-from <起始 id>` 就能分开看「调过的」和「没见过的」。
  只在前者上涨，说明是背下来了。
- **评委看不到人设**，只给角色简介；否则「像不像人」会退化成「像不像人设」。
- **中途别改判词标准**。真改了就把上一轮重审一遍，否则会把尺子的变化记成人设的功劳。
- **评委是模型，不是真人**，换一组能差十几分。分数看趋势和配对变化，别当绝对值。
