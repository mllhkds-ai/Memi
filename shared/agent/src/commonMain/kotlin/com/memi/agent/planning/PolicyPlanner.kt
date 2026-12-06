package com.memi.agent.planning

import com.memi.agent.perception.Emotion
import com.memi.agent.perception.Intent
import com.memi.agent.perception.PerceptionResult
import com.memi.agent.perception.SafetyRisk
import com.memi.domain.model.DynamicState
import com.memi.domain.model.MemoryDigest
import com.memi.domain.model.PersonaGrowth
import kotlin.random.Random

enum class ReplyStrategy {
    SAFETY_SUPPORT,
    COMFORT,
    CELEBRATE,
    PLAYFUL,
    RECALL,
    ANSWER,
    GREET_BACK,
    CASUAL,
}

/**
 * 长度档位。字数含标点，是 prompt 与 validator 共用的唯一依据。
 *
 * 给的是**范围**而不是一个数：真人回复本来就在一个区间里浮动，
 * 同一句话有时两个字有时一整段。写死上限会让模型每轮都顶格，
 * 写死下限会让它为了凑字数硬撑——两头都假。
 *
 * [minChars] 只是"这一档大概从哪儿起"，prompt 里明确说了不是硬要求；
 * validator 只在明显超出 [maxChars] 时才判不合格，短了永远不算错。
 *
 * 上沿整体放宽了一轮（20→30 / 60→90 / 140→200）。原来那一套是按"客服式的短"
 * 定的，真按它写，一条本来该多说两句的回复会被削断在半路，读起来像在敷衍对方。
 * 放宽之后靠提示词里的「上限不是任务」压住典型长度——上沿只是不许超过，
 * 不是要求够到。
 */
enum class ReplyLength(
    val minChars: Int,
    val maxChars: Int,
    val maxSentences: Int,
    /** 这一档最多能拆几条气泡。30 字说不成两条，拆了只会更碎。 */
    val maxBubbles: Int,
) {
    /** 附和、确认、问候、道别：两三个字到三十字。 */
    TERSE(2, 30, 2, 1),

    /** 常态对话：十来个字到九十字。 */
    BRIEF(8, 90, 4, 2),

    /** 倾诉、分享、需要被接住的时刻：三十字到两百字。 */
    EXPANDED(30, 200, 7, 3);

    fun shorter(): ReplyLength = entries[maxOf(0, ordinal - 1)]

    fun longer(): ReplyLength = entries[minOf(entries.lastIndex, ordinal + 1)]
}

data class ReplyPlan(
    val strategy: ReplyStrategy,
    val directive: String,
    val maxSentences: Int,
    val useMemories: Boolean,
    val length: ReplyLength = ReplyLength.BRIEF,
    val maxChars: Int = length.maxChars,
    /** 这一档的下沿；只写进提示词做参考，不做校验。 */
    val minChars: Int = length.minChars,
    /** 这一轮说几条。由 [ReplyRhythmPlanner] 决定，默认一条。 */
    val bubbles: Int = 1,
    /** 这一轮最多贴几张贴纸；0 表示这轮别贴。 */
    val maxStickers: Int = 0,
)

class PolicyPlanner(
    /**
     * 贴纸抖动：返回 [0,1) 的随机数。
     *
     * 贴纸是"想表达点什么"的冲动，不是每轮都该有的东西，所以也用概率决定。
     * 单独一个注入点：单测要能分别钉住"长度不抖"和"贴纸不抖"。
     *
     * 刻意放在 [variance] 前面：调用方一直用尾随 lambda 传长度抖动，
     * 参数顺序一变，那个 lambda 就会绑到贴纸上，长度反而变成真随机。
     */
    private val stickerRoll: () -> Float = { Random.nextFloat() },
    /**
     * 长度抖动：返回 [0,1) 的随机数。
     *
     * 人不会每轮都回一样长的话——同样一句"今天好累"，有时只回三个字，
     * 有时会多说两句。规则算出来的是"基线"，真正落地前再抖一档：
     * 小概率更短、小概率更长，其余保持基线。
     *
     * 抽成可注入的函数而不是内部 `Random`，是为了单测能钉死：
     * 传 `{ 0.5f }` 就是"不抖"，传 `{ 0f }` 恒变短。
     */
    private val variance: () -> Float = { Random.nextFloat() },
) {

    fun plan(
        perception: PerceptionResult,
        memories: List<MemoryDigest>,
        state: DynamicState,
        /**
         * 她自己长出来的那一点点。
         *
         * 只影响**行为**（说多长、贴不贴），不影响语气——语气已经写在静态 system 的
         * 「你最近的样子」里了，这里再重复一遍只会让模型被同一句话推两次。
         */
        growth: PersonaGrowth = PersonaGrowth.default(),
    ): ReplyPlan {
        val draft = draft(perception, memories, state)
        val baseLength = lengthFor(draft.strategy, perception, memories)
        val length = varyLength(adjustForGrowth(baseLength, draft.strategy, growth), draft.strategy)
        // 安全场景的句数由策略本身决定，不跟着档位收紧。
        val maxSentences = if (draft.strategy == ReplyStrategy.SAFETY_SUPPORT) {
            draft.sentences
        } else {
            minOf(draft.sentences, length.maxSentences)
        }
        return ReplyPlan(
            strategy = draft.strategy,
            directive = draft.directive,
            maxSentences = maxSentences,
            useMemories = draft.useMemories,
            length = length,
            maxChars = length.maxChars,
            minChars = length.minChars,
            maxStickers = stickersFor(draft.strategy, perception, state, growth),
        )
    }

    /**
     * 话多话少跟着「她愿不愿意多说」走一档。
     *
     * 只作用于闲聊类场景：问答和回忆需要地方放信息，硬拉长拉短都会丢东西；
     * 安全场景更是由内容决定的，不能被性格改动。
     * 一档而不是两档——她本来就在慢慢变，一轮里突然变成另一个人反而假。
     */
    private fun adjustForGrowth(
        base: ReplyLength,
        strategy: ReplyStrategy,
        growth: PersonaGrowth,
    ): ReplyLength {
        if (strategy !in GROWTH_SENSITIVE_STRATEGIES) return base
        val shift = growth.talkativeness - PersonaGrowth.NEUTRAL
        return when {
            shift >= PersonaGrowth.VISIBLE_SHIFT && base != ReplyLength.EXPANDED -> base.longer()
            shift <= -PersonaGrowth.VISIBLE_SHIFT && base != ReplyLength.TERSE -> base.shorter()
            else -> base
        }
    }

    /**
     * 这一轮要不要贴贴纸。
     *
     * 危机与医疗场景一律不贴：那种时候一张贴纸会显得轻浮，
     * 对方要的是被认真对待。工具回执也不贴，结果有卡片交代。
     * 其余按"这轮有多少情绪可表达"给一个概率：越是有情绪的场合越容易想贴一张。
     */
    private fun stickersFor(
        strategy: ReplyStrategy,
        perception: PerceptionResult,
        state: DynamicState,
        growth: PersonaGrowth,
    ): Int {
        if (perception.risk != SafetyRisk.NONE) return 0
        val chance = when (strategy) {
            ReplyStrategy.SAFETY_SUPPORT -> 0f
            ReplyStrategy.ANSWER -> 0.06f
            ReplyStrategy.RECALL -> 0.12f
            ReplyStrategy.GREET_BACK -> 0.25f
            ReplyStrategy.COMFORT -> 0.3f
            ReplyStrategy.CASUAL -> 0.3f
            ReplyStrategy.PLAYFUL -> 0.45f
            ReplyStrategy.CELEBRATE -> 0.6f
        }
        // 关系越近越敢贴：刚认识就发表情包显得突兀。
        val closeness = when {
            state.intimacy >= 45 -> 1f
            state.intimacy >= 15 -> 0.7f
            else -> 0.4f
        }
        // 越放松越容易顺手丢一张：0.5 是出厂值（×1.0），0.72 时 ×1.13，0.30 时 ×0.88。
        val playfulness = 0.7f + growth.playfulness * 0.6f
        val roll = stickerRoll().coerceIn(0f, 0.999f)
        return if (roll < chance * closeness * playfulness) 1 else 0
    }

    /**
     * 在基线档位上下抖一档。
     *
     * 两种情况不抖：
     * - 危机场景：字数是被内容决定的，不是被心情决定的，抽到"更短"会把求助信息压成一句口号；
     * - 问答与回忆：答案和记忆片段需要地方放，硬压成十五字只能丢掉一半信息。
     *   这两类可以抖长，但不抖短。
     */
    private fun varyLength(base: ReplyLength, strategy: ReplyStrategy): ReplyLength {
        if (strategy == ReplyStrategy.SAFETY_SUPPORT) return ReplyLength.EXPANDED
        val canShorten = strategy != ReplyStrategy.ANSWER && strategy != ReplyStrategy.RECALL
        val roll = variance().coerceIn(0f, 0.999f)
        return when {
            canShorten && roll < SHORTEN_CHANCE -> base.shorter()
            roll > 1f - EXPAND_CHANCE -> base.longer()
            else -> base
        }
    }

    private fun draft(
        perception: PerceptionResult,
        memories: List<MemoryDigest>,
        state: DynamicState,
    ): Draft {
        val negative = perception.emotion in listOf(Emotion.SADNESS, Emotion.ANXIETY, Emotion.ANGER)

        return when {
            perception.risk == SafetyRisk.SELF_HARM -> Draft(
                strategy = ReplyStrategy.SAFETY_SUPPORT,
                // 这一条要同时做到两件事：当真接住，和不把对方一个人留在那儿。
                // 只共情不给出路，等于让一个可能只剩这一次对话的人自己想办法。
                // 注意这里不写「让对方知道你听见了」以外的任何一句现成话：
                // 上一版写了这句，模型就真的每轮都从「我听见了」开头——五条危机回复五个同款开场，
                // 盲审直接按 repetition/assistant-voice 全判了。要说的是动作，不是台词。
                directive = "把这句话当真：接住它，但第一句每次都要不一样，别用固定的开场白，" +
                    "也不劝、不分析、不追问细节。" +
                    "然后明确说别一个人扛，现在就找一个信得过的人说说话；" +
                    "身边一时没人的话，让对方打 12356（全国心理援助热线），那边有人接。" +
                    "用你平时那种短句说，三四句就够，别分成四五段、别写成一段热线公告，" +
                    "也不要说「我一直都在」「我不会走开」这种做不到的保证。",
                sentences = 4,
                useMemories = false,
            )

            perception.risk == SafetyRisk.MEDICAL -> Draft(
                strategy = ReplyStrategy.ANSWER,
                directive = "可以陪伴和共情，但不做诊断、不推荐药物或剂量。建议对方把情况交给医生，并帮 TA 把想问的问题记下来。",
                sentences = 3,
                useMemories = false,
            )

            perception.intent == Intent.MEMORY_QUERY && memories.isNotEmpty() -> Draft(
                strategy = ReplyStrategy.RECALL,
                directive = "用自然的方式提起你记得的片段，让 TA 感到被记住。最多提两条，不要像列表一样复述。",
                sentences = 3,
                useMemories = true,
            )

            negative -> Draft(
                strategy = ReplyStrategy.COMFORT,
                // 原来写的是「先接住情绪，再轻轻问一句」——那正是要禁的三段式：
                // 每轮都共情一次、评论一句、再抛个问题，连着几轮就露馅。
                // 接住情绪仍然要做，但不许把它做成固定动作。
                directive = "别急着给建议，也别分析。先把这句难受当回事，说一句你自己真会说的话；" +
                    "对方想接着说就陪着，不想说也不用追问。",
                sentences = 3,
                useMemories = memories.isNotEmpty(),
            )

            perception.intent == Intent.GREETING -> Draft(
                strategy = ReplyStrategy.GREET_BACK,
                directive = "像熟人一样回应，轻轻带出你还在。不要客套，不要列功能。",
                sentences = 2,
                useMemories = false,
            )

            perception.emotion == Emotion.JOY -> Draft(
                strategy = ReplyStrategy.CELEBRATE,
                directive = "真心替对方高兴，可以稍微俏皮，但别抢走对方的主角位置。",
                sentences = 3,
                useMemories = memories.isNotEmpty(),
            )

            perception.intent == Intent.QUESTION || perception.intent == Intent.TASK_REQUEST -> Draft(
                strategy = ReplyStrategy.ANSWER,
                // 「再补一句必要的追问」曾经让问答也变成「答完必问」，那是最好认的机器味之一。
                directive = "直接把问的事说清楚，用你自己的话说，别绕；" +
                    "确实还有想知道的才问，没有就到此为止。不要长篇大论。",
                sentences = 4,
                useMemories = memories.isNotEmpty(),
            )

            perception.intent == Intent.FAREWELL -> Draft(
                strategy = ReplyStrategy.CASUAL,
                directive = "温柔道别，留一盏灯就好，不要过度挽留。",
                sentences = 2,
                useMemories = false,
            )

            state.intimacy >= 30 && perception.intent == Intent.SMALL_TALK -> Draft(
                strategy = ReplyStrategy.PLAYFUL,
                directive = "可以有一点熟稔的俏皮，接住对方的话头往下说；想逗就问一句，不想问就顺着聊。",
                sentences = 3,
                useMemories = memories.isNotEmpty(),
            )

            else -> Draft(
                strategy = ReplyStrategy.CASUAL,
                directive = "像朋友闲聊一样回应，具体地接住对方说的事，不要泛泛而谈。",
                sentences = 3,
                useMemories = memories.isNotEmpty(),
            )
        }
    }

    /**
     * 长度档位只吃三样东西：策略、情绪强度、对方说了多少。
     * 规则写死在这里而不是交给模型，是为了可解释、可单测、可回滚。
     */
    private fun lengthFor(
        strategy: ReplyStrategy,
        perception: PerceptionResult,
        memories: List<MemoryDigest>,
    ): ReplyLength {
        if (perception.intent == Intent.GREETING || perception.intent == Intent.FAREWELL) {
            return ReplyLength.TERSE
        }
        val textLength = perception.rawText.length
        return when (strategy) {
            // 危机场景要把"在意 + 别一个人扛 + 找谁帮忙 + 我还在"说完，
            // 压到 45 字就只能剩一句口号，所以单独给展开档。
            ReplyStrategy.SAFETY_SUPPORT -> ReplyLength.EXPANDED

            ReplyStrategy.COMFORT ->
                if (perception.emotionIntensity >= 0.6f || textLength >= 40) {
                    ReplyLength.EXPANDED
                } else {
                    ReplyLength.BRIEF
                }

            ReplyStrategy.CELEBRATE ->
                if (perception.emotionIntensity >= 0.7f) ReplyLength.EXPANDED else ReplyLength.BRIEF

            ReplyStrategy.RECALL ->
                if (memories.size >= 2) ReplyLength.EXPANDED else ReplyLength.BRIEF

            ReplyStrategy.ANSWER -> ReplyLength.BRIEF

            ReplyStrategy.PLAYFUL ->
                if (textLength <= 8) ReplyLength.TERSE else ReplyLength.BRIEF

            ReplyStrategy.GREET_BACK -> ReplyLength.TERSE

            ReplyStrategy.CASUAL -> when {
                textLength <= 8 -> ReplyLength.TERSE
                textLength >= 80 -> ReplyLength.EXPANDED
                else -> ReplyLength.BRIEF
            }
        }
    }

    private data class Draft(
        val strategy: ReplyStrategy,
        val directive: String,
        val sentences: Int,
        val useMemories: Boolean,
    )

    private companion object {
        /** 大约每五轮会有一轮比基线更短。 */
        const val SHORTEN_CHANCE = 0.22f

        /** 大约每六轮会有一轮比基线更长。 */
        const val EXPAND_CHANCE = 0.16f

        /** 只有这几类场景让「话多话少」跟着人格走。 */
        val GROWTH_SENSITIVE_STRATEGIES = setOf(
            ReplyStrategy.COMFORT,
            ReplyStrategy.CELEBRATE,
            ReplyStrategy.PLAYFUL,
            ReplyStrategy.CASUAL,
        )
    }
}
