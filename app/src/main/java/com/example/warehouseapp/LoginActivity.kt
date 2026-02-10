package com.example.warehouseapp

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class LoginActivity : AppCompatActivity() {

    private lateinit var warehouseCodeEditText: EditText
    private lateinit var loginButton: Button
    private lateinit var errorTextView: TextView

    companion object {
        const val PREFS_NAME = "WarehousePrefs"
        const val WAREHOUSE_CODE = "warehouse_code"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Проверяем, есть ли уже сохранённый код склада
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedCode = prefs.getString(WAREHOUSE_CODE, null)

        if (!savedCode.isNullOrEmpty()) {
            // Код уже есть — переходим на главный экран
            goToMain()
            return
        }

        setContentView(R.layout.activity_login)

        warehouseCodeEditText = findViewById(R.id.warehouseCodeEditText)
        loginButton = findViewById(R.id.loginButton)
        errorTextView = findViewById(R.id.errorTextView)

        loginButton.setOnClickListener {
            val code = warehouseCodeEditText.text.toString().trim().uppercase()

            if (code.isEmpty()) {
                showError("Введіть код складу")
                return@setOnClickListener
            }

            if (code.length < 2) {
                showError("Код занадто короткий")
                return@setOnClickListener
            }

            // Сохраняем код склада
            prefs.edit().putString(WAREHOUSE_CODE, code).apply()

            Toast.makeText(this, "✓ Вхід виконано: $code", Toast.LENGTH_SHORT).show()
            goToMain()
        }
    }

    private fun showError(message: String) {
        errorTextView.text = message
        errorTextView.visibility = android.view.View.VISIBLE
    }

    private fun goToMain() {
        val intent = Intent(this, MainActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }
}