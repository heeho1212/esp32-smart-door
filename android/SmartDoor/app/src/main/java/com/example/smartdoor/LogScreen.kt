package com.example.smartdoor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun LogScreen(logs: List<DoorLog>) {
    DoorPage {
        DoorPageTitle("활동 기록", "기기에서 있었던 일을 확인해요")
        if (logs.isEmpty()) {
            DoorCard {
                Text("아직 기록이 없어요", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold)
                DoorMutedText("문을 열거나 설정을 바꾸면 여기에 표시돼요.")
            }
        } else {
            DoorCard {
                logs.forEach { entry ->
                    Row(verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(entry.message, style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium)
                            DoorMutedText(entry.time)
                        }
                    }
                }
            }
        }
    }
}
