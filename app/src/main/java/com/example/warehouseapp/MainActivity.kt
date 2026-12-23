package com.example.warehouseapp

import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import com.google.android.material.navigation.NavigationView

class MainActivity : AppCompatActivity() {

    companion object {
        const val OPEN_SIZE_GRID = "OPEN_SIZE_GRID"
        const val SEARCH_ARTICLE = "SEARCH_ARTICLE"
    }

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var navigationView: NavigationView
    private lateinit var navDrawer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Дані завантажуються у фоні одразу після входу, до відкриття першого екрана
        FirebaseManager.init(this)
        CellStore.start()
        Catalog.init(this)

        drawerLayout = findViewById(R.id.drawerLayout)
        navigationView = findViewById(R.id.navigationView)
        navDrawer = findViewById(R.id.navDrawer)

        navigationView.setNavigationItemSelectedListener { menuItem ->
            val fragment: Fragment? = when (menuItem.itemId) {
                R.id.nav_cells -> CellsFragment()
                R.id.nav_size_grid -> SizeGridFragment()
                R.id.nav_sales -> SalesFragment()
                R.id.nav_receiving -> ReceivingFragment()
                R.id.nav_inventory -> InventoryFragment()
                else -> null
            }
            if (fragment != null) {
                loadFragment(fragment)
                menuItem.isChecked = true
            }
            drawerLayout.closeDrawers()
            true
        }

        findViewById<LinearLayout>(R.id.nav_logout_container).setOnClickListener {
            drawerLayout.closeDrawers()
            showLogoutConfirmDialog()
        }

        // Вкладка за замовчуванням — розмірна сітка
        if (savedInstanceState == null || intent.getBooleanExtra(OPEN_SIZE_GRID, false)) {
            showSizeGrid()
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null && intent.getBooleanExtra(OPEN_SIZE_GRID, false)) {
            setIntent(intent)
            showSizeGrid()
        }
    }

    private fun showSizeGrid() {
        loadFragment(SizeGridFragment())
        navigationView.setCheckedItem(R.id.nav_size_grid)
    }

    private fun loadFragment(fragment: Fragment) {
        // Колір рядка стану збігається з шапкою вкладки
        window.statusBarColor = android.graphics.Color.parseColor(
            when (fragment) {
                is CellsFragment -> "#1D4ED8"
                is SizeGridFragment -> "#15803D"
                is SalesFragment -> "#C73A3F"
                is ReceivingFragment -> "#C77700"
                is InventoryFragment -> "#5B3BC4"
                else -> "#1E3A8A"
            }
        )
        supportFragmentManager.beginTransaction()
            .replace(R.id.contentFrame, fragment)
            .commit()
    }

    fun openDrawer() {
        drawerLayout.openDrawer(navDrawer)
    }

    private fun showLogoutConfirmDialog() {
        AlertDialog.Builder(this)
            .setTitle("Вихід")
            .setMessage("Ви впевнені, що хочете вийти зі складу\n ${FirebaseManager.warehouseCode}?")
            .setPositiveButton("Так, вийти") { _, _ ->
                getSharedPreferences(LoginActivity.PREFS_NAME, MODE_PRIVATE)
                    .edit().remove(LoginActivity.WAREHOUSE_CODE).apply()
                startActivity(Intent(this, LoginActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                })
                finish()
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }
}
