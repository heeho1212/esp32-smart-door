package com.example.smartdoor

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.material3.Slider
import kotlin.math.roundToInt
import androidx.compose.ui.text.font.FontWeight

@Composable
fun SafetyScreen(state: SmartDoorState, settings: DoorSettings,
    onChange: (DoorSettings) -> Unit, onSafe: () -> Unit, onHelp: () -> Unit) {
    val sensorReady = settings.ultrasonicInstalled && settings.ultrasonicEnabled
    DoorPage {
        DoorPageTitle("안전 확인", "문 앞 상황을 살피고 먼저 확인해요")
        DoorCard {
            DoorToggleRow("갑작스러운 감지 사라짐 확인",
                if (sensorReady) "센서가 문 앞을 살피고 있어요" else "센서를 연결하면 사용할 수 있어요",
                settings.safetyCheck,
                { onChange(settings.copy(safetyCheck = it)) }, enabled = sensorReady)
            DoorInfoRow("가까운 거리 기준", "${settings.safetyNearCm} cm")
            Slider(value = settings.safetyNearCm.toFloat(),
                onValueChange = { onChange(settings.copy(safetyNearCm = it.roundToInt())) },
                valueRange = 20f..150f, colors = doorSliderColors())
            DoorInfoRow("응답 대기 시간", "${settings.safetyResponseSeconds}초")
            Slider(value = settings.safetyResponseSeconds.toFloat(),
                onValueChange = { onChange(settings.copy(safetyResponseSeconds = it.roundToInt())) },
                valueRange = 10f..120f, colors = doorSliderColors())
        }
        DoorCard {
            DoorLabel("문 앞 감지 센서")
            Text(if (sensorReady)
                state.distanceCm?.let { "현재 %.1f cm".format(it) } ?: "측정값을 기다리고 있어요"
                else "센서 연결 전이에요",
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            DoorMutedText("기준 거리 안에서 감지되다가 천천히 멀어지는 과정 없이 갑자기 사라지면 10초 후 확인해요. 센서만으로 실제 쓰러짐을 판별하지는 못해요.")
            DoorMutedText(state.safetyMessage)
            if (state.safetyMessage == "도움을 요청했습니다")
                DoorSecondaryButton("확인 · 다시 감지", { SafetyMonitor.restart() })
        }
        DoorSectionTitle("도움 요청")
        DoorCard {
            Text("먼저 본인에게 확인해요", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold)
            DoorMutedText("응답 대기 시간 안에 응답하지 않으면 ‘도움을 요청했습니다’ 메시지를 표시해요. 실제 외부 연락은 전송되지 않아요.")
        }
    }
}
