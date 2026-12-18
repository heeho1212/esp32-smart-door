package com.example.smartdoor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun AutoOpenScreen(
    state: SmartDoorState,
    settings: DoorSettings,
    calibrating: Boolean,
    onAutoToggle: () -> Unit,
    onCalibrate: () -> Unit,
    onChange: (DoorSettings) -> Unit,
    onQuickMode: (String) -> Unit
) {
    DoorPage {
        DoorPageTitle("자동 열림", "휴대폰을 가지고 문 앞으로 오면 열어드려요")

        DoorCard {
            DoorToggleRow("가까이 가면 열기", "문 앞에서 잠시 머물면 문손잡이를 눌러요",
                settings.autoOpen, { onAutoToggle() })
            DoorPill(if (settings.autoOpen) "사용 중" else "꺼짐", settings.autoOpen)
        }

        DoorSectionTitle("문 앞 거리 맞추기")
        DoorCard {
            DoorLabel("STEP 01")
            Text("문이 열렸으면 하는 위치에 서주세요", style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold)
            DoorMutedText("문을 닫고 평소 서는 위치에서 약 5초 동안 신호를 측정해요.")
            DoorPrimaryButton(if (calibrating) "측정 중..." else "지금 위치를 기준으로 설정",
                onCalibrate, enabled = !calibrating && state.connected)
            DoorMutedText(state.calibrationText)
        }

        DoorSectionTitle("빠른 사용 설정")
        DoorCard {
            listOf(
                "귀가할 때" to "접근하면 한 번 열어요",
                "짐을 들고 있을 때" to "다시 접근해도 열 수 있어요",
                "환기할 때" to "짧은 간격으로 다시 열 수 있어요",
                "장시간 외출" to "자동 열림을 꺼요"
            ).forEach { (mode, detail) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(mode, style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold)
                        DoorMutedText(detail)
                    }
                    if (settings.quickMode == mode) DoorPill("선택됨")
                    else TextButton(onClick = { onQuickMode(mode) }) { Text("선택") }
                }
            }
        }

        DoorSectionTitle("사용 시간")
        DoorCard {
            DoorToggleRow("밤에는 자동 열림 쉬기", "정해둔 시간에만 자동으로 열려요",
                settings.quietHours,
                { onChange(settings.copy(quietHours = it)) })
            Text("시작  %02d:00".format(settings.activeStartMinutes / 60),
                fontWeight = FontWeight.SemiBold)
            Slider(value = (settings.activeStartMinutes / 60).toFloat(),
                onValueChange = { onChange(settings.copy(activeStartMinutes = it.roundToInt() * 60)) },
                valueRange = 0f..23f, colors = doorSliderColors())
            Text("종료  %02d:00".format(settings.activeEndMinutes / 60),
                fontWeight = FontWeight.SemiBold)
            Slider(value = (settings.activeEndMinutes / 60).toFloat(),
                onValueChange = { onChange(settings.copy(activeEndMinutes = it.roundToInt() * 60)) },
                valueRange = 0f..23f, colors = doorSliderColors())
            DoorMutedText("이 시간 밖에서도 앱에서 직접 문을 열 수 있어요.")
        }
        DoorMutedText("자동 열림은 앱 화면이 열려 있고 기기가 연결된 동안 작동해요.")
    }
}
