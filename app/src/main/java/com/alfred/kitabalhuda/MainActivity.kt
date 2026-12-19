package com.alfred.kitabalhuda

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.navigation.findNavController
import kotlinx.coroutines.launch
import androidx.navigation.ui.AppBarConfiguration
import androidx.navigation.ui.setupActionBarWithNavController
import androidx.navigation.ui.setupWithNavController
import com.alfred.kitabalhuda.databinding.ActivityMainBinding
import com.alfred.kitabalhuda.ui.player.PlayerUiState
import com.alfred.kitabalhuda.ui.player.PlayerViewModel
import com.alfred.kitabalhuda.utils.DialogManager
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val playerViewModel: PlayerViewModel by viewModel()
    private val dialogManager: DialogManager by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Gestion des WindowInsets pour Android 15 Edge-to-Edge
        ViewCompat.setOnApplyWindowInsetsListener(binding.container) { _, windowInsets ->
            val statusInsets = windowInsets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navInsets = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars())
            binding.appBarLayout.updatePadding(top = statusInsets.top)
            binding.navView.updatePadding(bottom = navInsets.bottom)
            windowInsets
        }

        val navView: BottomNavigationView = binding.navView

        val navHostFragment = supportFragmentManager.findFragmentById(R.id.nav_host_fragment_activity_main) as androidx.navigation.fragment.NavHostFragment
        val navController = navHostFragment.navController
        // No AppBarConfiguration needed if we want full custom look, or update IDs if we keep it.
        // For now, let's just link it.
        navView.setupWithNavController(navController)
        
        // Initialize ViewModel to bind service
        playerViewModel.playerUiState.observe(this) { state ->
            binding.miniPlayerContainer.visibility = if (state !is PlayerUiState.Idle) {
                android.view.View.VISIBLE
            } else {
                android.view.View.GONE
            }
        }
        
        // Setup Toolbar
        binding.toolbar.inflateMenu(R.menu.home_menu)
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.settings_button -> {
                    val intent = android.content.Intent(this, com.alfred.kitabalhuda.ui.settings.SettingsActivity::class.java)
                    startActivity(intent)
                    true
                }
                else -> false
            }
        }
        
        // Hide toolbar on Quran and Library tabs
        navController.addOnDestinationChangedListener { _, destination, _ ->
            when (destination.id) {
                R.id.navigation_discover -> {
                    binding.appBarLayout.visibility = android.view.View.VISIBLE
                }
                else -> {
                    binding.appBarLayout.visibility = android.view.View.GONE
                }
            }
        }
        
        // Afficher les dialogs distants si nécessaire
        lifecycleScope.launch {
            dialogManager.showIfNeeded(this@MainActivity)
        }
    }
}