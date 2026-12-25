package xyz.vember31.tv.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

@Composable
inline fun <reified T : ViewModel> tvViewModel(key: String? = null, crossinline create: () -> T): T =
    viewModel(key = key, factory = viewModelFactory { initializer { create() } })
