package com.truescale.syncapp

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.truescale.syncapp.api.ApiClient
import com.truescale.syncapp.api.LoginRequest
import com.truescale.syncapp.databinding.ActivityLoginBinding
import com.truescale.syncapp.utils.SessionManager
import kotlinx.coroutines.launch

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private lateinit var sessionManager: SessionManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        sessionManager = SessionManager(this)

        // Check if user is already logged in
        if (sessionManager.isLoggedIn()) {
            navigateToMain()
            return
        }

        setupUI()
    }

    private fun setupUI() {
        binding.btnLogin.setOnClickListener {
            val userId = binding.etUserId.text.toString().trim()
            val password = binding.etPassword.text.toString().trim()

            if (userId.isEmpty() || password.isEmpty()) {
                showError(getString(R.string.error_empty_fields))
                return@setOnClickListener
            }

            performLogin(userId, password)
        }
    }

    private fun performLogin(userId: String, password: String) {
        showLoading(true)

        lifecycleScope.launch {
            try {
                val response = ApiClient.apiService.login(LoginRequest(userId, password))

                if (response.isSuccessful && response.body() != null) {
                    val loginResponse = response.body()!!
                    
                    // Save token and user info
                    sessionManager.saveToken(loginResponse.token)
                    sessionManager.saveUserId(loginResponse.userId ?: userId)
                    
                    showLoading(false)
                    navigateToMain()
                } else {
                    showLoading(false)
                    val errorBody = response.errorBody()?.string()
                    showError(getString(R.string.error_login_failed))
                }
            } catch (e: Exception) {
                showLoading(false)
                showError(getString(R.string.error_network) + ": " + e.message)
            }
        }
    }

    private fun showLoading(isLoading: Boolean) {
        binding.progressBar.visibility = if (isLoading) View.VISIBLE else View.GONE
        binding.btnLogin.isEnabled = !isLoading
        binding.etUserId.isEnabled = !isLoading
        binding.etPassword.isEnabled = !isLoading
    }

    private fun showError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun navigateToMain() {
        val intent = Intent(this, MainActivity::class.java)
        startActivity(intent)
        finish()
    }
}
