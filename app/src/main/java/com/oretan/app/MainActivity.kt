package com.oretan.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.oretan.app.data.NoteRepository
import com.oretan.app.ui.editor.EditorScreen
import com.oretan.app.ui.editor.EditorViewModel
import com.oretan.app.ui.home.HomeScreen
import com.oretan.app.ui.home.HomeViewModel
import com.oretan.app.ui.theme.OretanTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        val repository = (application as OretanApplication).repository

        setContent {
            OretanTheme {
                OretanAppNavHost(repository = repository)
            }
        }
    }
}

@Composable
private fun OretanAppNavHost(repository: NoteRepository) {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = "home",
    ) {
        composable("home") {
            val vm: HomeViewModel = viewModel(factory = HomeViewModel.Factory(repository))
            HomeScreen(
                viewModel = vm,
                onOpenNote = { noteId ->
                    navController.navigate("editor/$noteId")
                },
            )
        }

        composable(
            route = "editor/{noteId}",
            arguments = listOf(navArgument("noteId") { type = NavType.LongType }),
        ) { backStackEntry ->
            val noteId = backStackEntry.arguments?.getLong("noteId") ?: 0L
            val vm: EditorViewModel = viewModel(
                key = "editor_$noteId",
                factory = EditorViewModel.Factory(noteId, repository),
            )
            EditorScreen(
                viewModel = vm,
                onNavigateBack = { navController.popBackStack() },
            )
        }
    }
}
