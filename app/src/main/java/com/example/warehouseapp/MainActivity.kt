package com.example.warehouseapp

import android.content.Intent
import android.os.Bundle
import android.widget.ImageButton
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import com.google.android.material.navigation.NavigationView

class MainActivity : AppCompatActivity() {

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var navigationView: NavigationView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Инициализируем FirebaseManager с кодом склада
        FirebaseManager.init(this)

        drawerLayout = findViewById(R.id.drawerLayout)
        navigationView = findViewById(R.id.navigationView)

        navigationView.setNavigationItemSelectedListener { menuItem ->
            when (menuItem.itemId) {
                R.id.nav_cells -> {
                    loadFragment(CellsFragment())
                    menuItem.isChecked = true
                }
                R.id.nav_size_grid -> {
                    loadFragment(SizeGridFragment())
                    menuItem.isChecked = true
                }
                R.id.nav_sales -> {
                    loadFragment(SalesFragment())
                    menuItem.isChecked = true
                }
                R.id.nav_receiving -> {
                    loadFragment(ReceivingFragment())
                    menuItem.isChecked = true
                }
                R.id.nav_logout -> {
                    showLogoutConfirmDialog()
                }
            }
            drawerLayout.closeDrawers()
            true
        }

        // Проверяем, нужно ли открыть размерную сетку
        if (intent.getBooleanExtra("OPEN_SIZE_GRID", false)) {
            loadFragment(SizeGridFragment())
            navigationView.setCheckedItem(R.id.nav_size_grid)
        } else {
            // Загружаем фрагмент по умолчанию
            if (savedInstanceState == null) {
                loadFragment(CellsFragment())
                navigationView.setCheckedItem(R.id.nav_cells)
            }
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.let {
            if (it.getBooleanExtra("OPEN_SIZE_GRID", false)) {
                loadFragment(SizeGridFragment())
                navigationView.setCheckedItem(R.id.nav_size_grid)
            }
        }
    }

    private fun loadFragment(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.contentFrame, fragment)
            .commit()
    }

    fun openDrawer() {
        drawerLayout.openDrawer(navigationView)
    }

    private fun showLogoutConfirmDialog() {
        AlertDialog.Builder(this)
            .setTitle("Вихід")
            .setMessage("Ви впевнені, що хочете вийти зі складу\n ${FirebaseManager.getWarehouseCode()}?")
            .setPositiveButton("Так, вийти") { _, _ ->
                val prefs = getSharedPreferences("WarehousePrefs", MODE_PRIVATE)
                prefs.edit().remove("warehouse_code").apply()

                val intent = Intent(this, LoginActivity::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                startActivity(intent)
                finish()
            }
            .setNegativeButton("Скасувати", null)
            .show()
    }
}