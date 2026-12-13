package nz.home.healthexport

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The privacy / permission-rationale screen Health Connect links to. */
class PrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("How HealthExport uses your data", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "HealthExport is a personal app. It reads steps, heart rate, weight, blood pressure, " +
                                "sleep, exercise and blood oxygen from Health Connect, summarises them, and writes CSV " +
                                "files to a folder in your own Google Drive. It sends the data nowhere else: no " +
                                "analytics, no crash reporting, no third parties. It never writes to Health Connect.",
                            Modifier.padding(top = 12.dp),
                        )
                    }
                }
            }
        }
    }
}
