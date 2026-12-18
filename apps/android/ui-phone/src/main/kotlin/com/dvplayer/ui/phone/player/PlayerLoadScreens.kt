package com.dvplayer.ui.phone.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dvplayer.design.DvRadius
import com.dvplayer.design.DvTheme
import com.dvplayer.design.DvType
import com.dvplayer.design.DvOnImage

private val titleColor = Color(0xFFF5F5F8)
private val bodyColor = DvOnImage.Secondary

/** 真实条目加载中。 */
@Composable
fun PlayerLoadingScreen(text: String = "正在连接源…") {
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = DvOnImage.Tertiary, fontSize = DvType.CardTitle.fontSize)
    }
}

/**
 * 打开失败。
 *
 * 播放页是壳层最深处出错的地方，这里必须把**原始错误**露出来（源没连上、
 * 路径过期、解码器不支持），否则只能去翻 logcat。
 */
@Composable
fun PlayerErrorScreen(message: String, onBack: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xFF141419)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "无法打开播放页",
                color = titleColor,
                fontSize = DvType.SectionTitle.fontSize,
                fontWeight = FontWeight.SemiBold,
            )
            Text(text = message, color = bodyColor, fontSize = DvType.Caption.fontSize, lineHeight = 18.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "返回",
                color = DvTheme.palette.accentInk,
                fontSize = DvType.CardTitle.fontSize,
                modifier = Modifier
                    .clickable(onClick = onBack)
                    .padding(vertical = 8.dp),
            )
        }
    }
}

/**
 * 播放中失败（起播失败、流断了、解码不了）时盖在画面上的提示。
 *
 * 和 [PlayerErrorScreen] 的区别：那一个是「播放页都没打开」，这个是
 * 「页在、内核打不开这个片」。所以不整页换掉，只压一层深色蒙层，下面还留着
 * 上一帧画面；给「重试」和「返回」两条路，retry 不会退出播放页。
 */
@Composable
fun PlayerPlaybackErrorOverlay(
    message: String,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    val p = DvTheme.palette
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xE6000000))
            // 蒙层吃掉点击，别让手势漏到下面的播放区（误触 seek / 暂停）。
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "播放失败",
                color = titleColor,
                fontSize = DvType.SectionTitle.fontSize,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = message,
                color = bodyColor,
                fontSize = DvType.Caption.fontSize,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "重试",
                    color = p.onAccent,
                    fontSize = DvType.CardTitle.fontSize,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(DvRadius.Poster))
                        .background(p.accent)
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 26.dp, vertical = 11.dp),
                )
                Text(
                    text = "返回",
                    color = titleColor,
                    fontSize = DvType.CardTitle.fontSize,
                    modifier = Modifier
                        .clip(RoundedCornerShape(DvRadius.Poster))
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable(onClick = onBack)
                        .padding(horizontal = 22.dp, vertical = 11.dp),
                )
            }
        }
    }
}
