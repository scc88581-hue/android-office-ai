package com.tools123.epubreader.ui.browser

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.ui.design.Tools123Icons

private val topics = linkedMapOf(
    "探索" to listOf("你有自我意识吗？", "你会从与用户的互动中学习吗？", "你能预测未来吗？", "人工智能是怎么工作的？", "你是怎么工作的？", "你是世界上最好的AI吗？"),
    "娱乐" to listOf("我们来玩角色扮演吧。", "如何准备一个派对？", "周末和朋友可以做些什么有趣的活动？", "推荐一些适合和朋友一起喝酒时玩的游戏。", "推荐一些适合和朋友一起玩的游戏。", "情侣约会可以怎么更有创意？", "给我一份泰国旅游攻略。", "如何和喜欢的人约会？"),
    "创意" to listOf("给我讲个笑话。", "帮我写一首关于希望的说唱。", "写一首关于AI的诗。", "给我写一个简短的童话。", "写一个简短的睡前故事。", "写一条关于法国旅行的推文。", "写一句励志格言。", "给我的老师Mary写一封感谢信。"),
    "教育" to listOf("如何学习西班牙语？", "如何提高学习时的记忆力？", "如何高效备考？", "有哪些学习习惯有助于提升成绩？", "学习时有哪些常见错误需要避免？", "学习时如何保持动力？", "怎样提高数学成绩？", "有哪些最有效的学习技巧？"),
    "商业" to listOf("如何开始创业？", "最好的投资方式是什么？", "想赚一百万，有哪5种常见方式？", "如何获得晋升？", "如果你是巴菲特，今年你会如何买股票？", "帮我写一个商业计划书模板。", "怎样更好地管理员工？", "怎么让业务持续增长和发展？"),
    "健康" to listOf("怎样减肥效果最好？", "如何进行冥想？", "什么是生酮饮食？", "哪些运动对整体健康最有帮助？", "如何改善睡眠质量？", "常见的健康问题有哪些？如何预防或治疗？", "空腹有氧是减肥的最佳方式吗？", "如何计算每日营养需求？"),
    "其他" to listOf("人生的意义是什么？", "AI将来会取代人类吗？", "世界上最高的山是哪一座？", "你最常被问到哪些问题？", "推荐一些电影。", "帮我检查一下代码。", "教我做日式寿司。", "宇宙中真的有外星人吗？"),
)
private val allSuggestions = (listOf("你是世界上最好的AI吗？", "写一句励志格言。", "最好的投资方式是什么？", "AI将来会取代人类吗？") +
    (0..7).flatMap { index -> topics.values.mapNotNull { it.getOrNull(index) } }).distinct()

@Composable
internal fun ChatSuggestions(onPick: (String) -> Unit) {
    var category by rememberSaveable { mutableStateOf("全部") }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    val pool = topics[category] ?: allSuggestions
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("建议", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { offset = (offset + 4) % pool.size }) { Text("换一批") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (listOf("全部") + topics.keys).forEach { name ->
                FilterChip(selected = category == name, onClick = { category = name; offset = 0 }, label = { Text(name) })
            }
        }
        repeat(4) { index ->
            val question = pool[(offset + index) % pool.size]
            Surface(onClick = { onPick(question) }, shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(question, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Icon(painterResource(Tools123Icons.chevronRight), contentDescription = null,
                        modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
