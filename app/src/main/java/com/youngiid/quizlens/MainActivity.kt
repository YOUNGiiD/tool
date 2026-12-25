package com.youngiid.quizlens

import android.app.Activity
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.core.content.ContextCompat
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.youngiid.quizlens.overlay.ScreenCaptureService
import com.youngiid.quizlens.ui.bankdetail.BankDetailScreen
import com.youngiid.quizlens.ui.home.HomeScreen
import com.youngiid.quizlens.ui.importwizard.ImportWizardScreen
import com.youngiid.quizlens.ui.settings.SettingsScreen
import com.youngiid.quizlens.ui.theme.QuizLensTheme

class MainActivity : ComponentActivity() {

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val intent = ScreenCaptureService.createStartIntent(this, result.resultCode, result.data!!)
            ContextCompat.startForegroundService(this, intent)
            Toast.makeText(this, "悬浮识题球已启动", Toast.LENGTH_SHORT).show()
            moveTaskToBack(true)
        } else {
            Toast.makeText(this, "未授予截屏权限，无法启动悬浮识题", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as QuizLensApp

        setContent {
            QuizLensTheme {
                QuizLensNavHost(
                    app = app,
                    onRequestStartCapture = { requestMediaProjection() },
                    onStopCapture = {
                        startService(ScreenCaptureService.createStopIntent(this))
                    }
                )
            }
        }
    }

    private fun requestMediaProjection() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }
}

@Composable
private fun QuizLensNavHost(
    app: QuizLensApp,
    onRequestStartCapture: () -> Unit,
    onStopCapture: () -> Unit
) {
    val navController = rememberNavController()

    NavHost(navController = navController, startDestination = "home") {
        composable("home") {
            HomeScreen(
                repository = app.repository,
                onRequestStartCapture = onRequestStartCapture,
                onStopCapture = onStopCapture,
                onOpenImportWizard = { navController.navigate("import") },
                onOpenBankDetail = { bankId -> navController.navigate("bank/$bankId") },
                onOpenSettings = { navController.navigate("settings") }
            )
        }

        composable("import") {
            ImportWizardScreen(
                repository = app.repository,
                onBack = { navController.popBackStack() },
                onImportCompleted = {
                    navController.popBackStack("home", inclusive = false)
                }
            )
        }

        composable(
            route = "bank/{bankId}",
            arguments = listOf(navArgument("bankId") { type = NavType.LongType })
        ) { backStackEntry ->
            val bankId = backStackEntry.arguments?.getLong("bankId") ?: return@composable
            BankDetailScreen(
                bankId = bankId,
                repository = app.repository,
                onBack = { navController.popBackStack() }
            )
        }

        composable("settings") {
            SettingsScreen(
                preferences = app.preferences,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
