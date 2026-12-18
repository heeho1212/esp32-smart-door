package com.example.smartdoor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun HomeScreen(
    state: SmartDoorState,
    settings: DoorSettings,
    onConnect: () -> Unit,
    onRegister: () -> Unit,
    onDoor: () -> Unit,
    onAutoToggle: () -> Unit,
    onSimpleToggle: () -> Unit,
    onAutoPage: () -> Unit
) {
    val doorReady = state.connected && state.authorized
    val returning = state.isOpen || state.heldOpen || state.moving &&
        state.targetAngle == (if (settings.reverseServo) settings.restAngle else settings.openAngle)
    val doorStatus = when {
        !state.connected -> "연결하면 사용할 수 있어요"
        !state.authorized -> "기기 인증을 기다리고 있어요"
        state.emergencyAlert -> "긴급 개방 경보가 울리고 있어요"
        state.doorDisabled -> "기기에서 열림이 차단됐어요"
        state.moving -> "문손잡이가 움직이고 있어요"
        state.isOpen -> "문손잡이를 누르고 있어요"
        else -> "문을 열 수 있어요"
    }
    val location = when {
        (!state.connected && !settings.virtualSignal) || state.averageRssi == null -> "기기 연결 후 확인"
        state.averageRssi!! >= settings.threshold -> "문 근처"
        state.averageRssi!! >= settings.threshold - 15 -> "조금 떨어져 있음"
        else -> "멀리 있음"
    }
    val motionProgress by animateFloatAsState(
        targetValue = if (state.moving && state.currentAngle != null && state.targetAngle != null) {
            val span = kotlin.math.abs(settings.openAngle - settings.restAngle).coerceAtLeast(1)
            (1f - kotlin.math.abs(state.targetAngle!! - state.currentAngle!!).toFloat() / span)
                .coerceIn(0f, 1f)
        } else if (state.isOpen) 1f else 0f,
        label = "doorMotion")
    val statusColor by animateColorAsState(
        if (state.emergencyAlert) MaterialTheme.colorScheme.error
        else if (doorReady) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "doorStatus")

    DoorPage {
        DoorPageTitle(if (settings.simpleMode) "문을 열어볼까요?" else "우리 집 문",
            if (settings.simpleMode) null else "필요할 때 바로 문손잡이를 눌러요")

        DoorCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DoorPill(if (doorReady) "연결됨" else "연결 필요", doorReady)
                Text(state.connectionText, Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!state.connected) DoorSecondaryButton("기기 연결하기", onConnect)
            DoorSecondaryButton("사용자 등록 · 재등록", onRegister)
            if (!state.connected) DoorMutedText(
                "처음 등록할 때는 기기 버튼을 3초간 눌러 LED가 깜빡인 뒤 연결하세요.")
            if (state.connected && !state.authorized)
                DoorMutedText("최초 등록: 기기 버튼을 3초간 눌러 LED가 깜빡일 때 연결하세요.")
        }

        DoorCard {
            DoorLabel("현관문")
            AnimatedContent(targetState = doorStatus, label = "doorStatusText") { text ->
                Text(text, style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold, color = statusColor)
            }
            Box(Modifier.fillMaxWidth().height(5.dp)
                .clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                Box(Modifier.fillMaxWidth(motionProgress).height(5.dp)
                    .background(statusColor, RoundedCornerShape(50)))
            }
            if (!settings.simpleMode)
                DoorMutedText(if (state.doorDisabled)
                    "기기 버튼 2회로 열림이 차단된 상태예요. 기기 버튼을 3회 누르면 차단이 풀리고 열린 상태로 유지돼요. 재등록으로 차단이 해제되지는 않아요."
                    else if (doorReady) "버튼을 누르면 문손잡이가 움직여요."
                    else "기기를 연결하고 인증하면 열 수 있어요.")
            DoorPrimaryButton(if (returning) "원위치로 돌아가기" else "문 열기",
                onDoor, enabled = doorReady && !state.doorDisabled)
        }

        DoorCard {
            DoorToggleRow("가까이 가면 자동으로 열기",
                if (settings.calibrated) "설정한 문 앞 거리에서 작동해요"
                else "먼저 문 앞 기준을 설정해주세요",
                settings.autoOpen, { onAutoToggle() })
            if (!settings.simpleMode) {
                TextButton(onClick = onAutoPage) {
                    Text("자동 열림 설정 보기  →", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (settings.simpleMode) {
            TextButton(onClick = onSimpleToggle) { Text("일반 화면으로 돌아가기") }
        } else {
            DoorSectionTitle("한눈에 보기")
            DoorCard {
                DoorInfoRow("내 위치", location)
                DoorInfoRow("문 열림 장치", if (doorReady) "사용 가능" else "연결 필요")
                DoorInfoRow("전원 상태", "측정 기능 없음")
            }
            TextButton(onClick = onSimpleToggle) { Text("간편 화면으로 보기") }
        }
    }
}
