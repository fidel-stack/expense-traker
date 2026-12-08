package com.xyrospace.expensetracker

import androidx.activity.ComponentActivity
import dagger.hilt.android.AndroidEntryPoint

/**
 * Empty debug-only activity so Compose tests can host UI that calls `hiltViewModel()`.
 *
 * `createComposeRule()` hosts content in a plain `ComponentActivity`, which has no Hilt component,
 * so every `hiltViewModel()` lookup fails with "does not implement GeneratedComponentManager".
 * This activity is annotated with [AndroidEntryPoint], giving the test composition the same
 * application-scoped graph the real app uses.
 */
@AndroidEntryPoint
class HiltTestActivity : ComponentActivity()
