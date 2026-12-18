package com.example.smartdoor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun AdminScreen(
    state: SmartDoorState,
    settings: DoorSettings,
    onChange: (DoorSettings) -> Unit,
    onApplyServo: () -> Unit,
    onOpenTest: () -> Unit,
    onCloseTest: () -> Unit,
    onAutoTest: () -> Unit,
    onSelfTest: () -> Unit,
    onReset: () -> Unit,
    onHardware: () -> Unit,
    onMonitor: () -> Unit,
    onDisconnect: () -> Unit
) {
    DoorPage {
        DoorPageTitle("관리자", "기기 상태와 동작을 상세히 관리해요")

        DoorCard {
            DoorLabel("관리 도구")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DoorSecondaryButton("하드웨어", onHardware, modifier = Modifier.weight(1f))
                DoorSecondaryButton("실시간 모니터", onMonitor, modifier = Modifier.weight(1f))
            }
        }

        DoorSectionTitle("연결")
        DoorCard {
            DoorPill(if (state.authorized) "사용 준비 완료" else state.reconnectStatus,
                state.authorized)
            DoorToggleRow("기기 자동 연결 유지", "앱을 닫아도 알림을 표시하며 연결을 유지해요",
                settings.autoReconnect,
                { onChange(settings.copy(autoReconnect = it)) })
            DoorInfoRow("재연결 시도", "${state.reconnectCount}회")
            DoorInfoRow("마지막 연결", state.lastConnectedAt)
            DoorInfoRow("최근 연결 실패", state.lastConnectFailure)
            DoorSecondaryButton("직접 연결 해제", onDisconnect, enabled = state.connected)
        }

        DoorSectionTitle("접근 신호")
        DoorCard {
            DoorToggleRow("가상 신호 사용", "실제 RSSI 대신 시험값을 사용해요",
                settings.virtualSignal,
                { onChange(settings.copy(virtualSignal = it, virtualActuator = false)) })
            if (settings.virtualSignal) {
                SettingSlider("가상 RSSI", settings.virtualRssi, -100..-30, "dBm") {
                    onChange(settings.copy(virtualRssi = it))
                }
                DoorPill(if (state.virtualConditionMet) "자동 열림 조건 충족" else "조건 미충족",
                    state.virtualConditionMet)
                DoorToggleRow("실제 서보 시험 허용", "가상 신호로 실제 장치를 움직여요",
                    settings.virtualActuator,
                    { onChange(settings.copy(virtualActuator = it)) })
            } else {
                DoorInfoRow("현재 RSSI", state.rssi?.let { "$it dBm" } ?: "데이터 없음")
            }
            DoorInfoRow("최근 평균", state.averageRssi?.let { "$it dBm" } ?: "데이터 없음")
            DoorInfoRow("자동 열림 기준", "${settings.threshold} dBm")
            DoorSecondaryButton("자동 열림 조건 시험", onAutoTest, enabled = state.connected)
            DoorMutedText(state.autoTestText)
        }

        DoorSectionTitle("접근 감지 세부 설정")
        DoorCard {
            SettingSlider("자동 열림 기준", settings.threshold, -95..-35, "dBm") {
                onChange(settings.copy(threshold = it, calibrated = true))
            }
            SettingSlider("평균 샘플 수", settings.sampleCount, 4..16, "회") {
                onChange(settings.copy(sampleCount = it))
            }
            SettingSlider("기준 유지시간", settings.holdMs, 500..5000, "ms") {
                onChange(settings.copy(holdMs = it))
            }
            SettingSlider("히스테리시스", settings.hysteresis, 3..20, "dBm") {
                onChange(settings.copy(hysteresis = it))
            }
            SettingSlider("자동 재개방 대기", settings.cooldownMs / 1000, 5..60, "초") {
                onChange(settings.copy(cooldownMs = it * 1000))
            }
        }

        DoorSectionTitle("서보")
        DoorCard {
            DoorInfoRow("열림 차단", if (state.doorDisabled) "켜짐 · 기기 버튼 3회로 해제" else "꺼짐")
            DoorInfoRow("긴급 경보", if (state.emergencyAlert) "작동 중" else "꺼짐")
            DoorInfoRow("현재 각도", state.currentAngle?.let { "$it°" } ?: "데이터 없음")
            DoorInfoRow("목표 각도", state.targetAngle?.let { "$it°" } ?: "데이터 없음")
            SettingSlider("대기 각도", settings.restAngle, 10..(settings.openAngle - 5), "°") {
                onChange(settings.copy(restAngle = it))
            }
            SettingSlider("개방 각도", settings.openAngle, (settings.restAngle + 5)..170, "°") {
                onChange(settings.copy(openAngle = it))
            }
            DoorToggleRow("회전 방향 반대로", "대기와 개방 각도의 물리 방향을 바꿔요",
                settings.reverseServo, { onChange(settings.copy(reverseServo = it)) })
            SettingSlider("1° 기준 이동 시간", settings.servoDelayMs, 5..50, "ms") {
                onChange(settings.copy(servoDelayMs = it))
            }
            SettingSlider("누른 상태 유지", settings.pressTimeMs / 100, 2..50, "×100ms") {
                onChange(settings.copy(pressTimeMs = it * 100))
            }
            DoorPrimaryButton("서보 설정 적용", onApplyServo, enabled = state.authorized)
            DoorMutedText("각도는 10°~170°로 제한돼요. 실제 손잡이의 움직임 범위를 확인하세요.")
        }

        DoorSectionTitle("동작 시험")
        DoorCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DoorSecondaryButton("문 열기", onOpenTest, state.authorized,
                    Modifier.weight(1f))
                DoorSecondaryButton("원위치", onCloseTest, state.authorized,
                    Modifier.weight(1f))
            }
            DoorSecondaryButton("기기 자가진단", onSelfTest, enabled = state.authorized)
            DoorMutedText(state.selfTestText)
        }

        DoorSectionTitle("설정 관리")
        DoorCard {
            DoorSecondaryButton("설정 기본값 복원", onReset)
            DoorMutedText("배터리 전압은 측정 회로가 없어 표시하지 않아요.")
        }
    }
}

@Composable
private fun SettingSlider(label: String, value: Int, range: IntRange, unit: String,
    onValueChange: (Int) -> Unit) {
    androidx.compose.foundation.layout.Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("$value $unit", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
        Slider(value = value.coerceIn(range.first, range.last).toFloat(),
            onValueChange = { onValueChange(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            colors = doorSliderColors())
    }
}
