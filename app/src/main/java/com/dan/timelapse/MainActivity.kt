package com.dan.timelapse

import android.os.Bundle
import android.view.MenuItem
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.dan.timelapse.screens.AppFragment
import com.dan.timelapse.screens.BusyDialog
import com.dan.timelapse.screens.MainFragment
import com.dan.timelapse.utils.Settings


class MainActivity : AppCompatActivity() {
    private val stack = mutableListOf<Pair<String, AppFragment>>()
    val settings: Settings by lazy { Settings(this) }

    init {
        BusyDialog.create(this)
    }

    private fun popView(homeButton: Boolean = false): Boolean {
        if (stack.size <= 1) return false

        val prevFragment = stack.removeLast().second
        val item = stack.last()

        prevFragment.onBack(homeButton)

        val transaction = supportFragmentManager.beginTransaction()
        transaction.show(item.second)
        transaction.remove(prevFragment)
        transaction.commit()

        supportActionBar?.setDisplayHomeAsUpEnabled(stack.size > 1)
        supportActionBar?.title = item.first

        return true
    }

    fun pushView(title: String, fragment: AppFragment) {
        val prevFragment: AppFragment? = if (stack.isEmpty()) null else stack.last().second

        stack.add( Pair(title, fragment) )

        val transaction = supportFragmentManager.beginTransaction()
        if (null != prevFragment) transaction.hide(prevFragment)
        transaction.add(R.id.app_fragment, fragment)
        transaction.commit()

        supportActionBar?.setDisplayHomeAsUpEnabled(stack.size > 1)
        supportActionBar?.title = title
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        initApp()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (android.R.id.home == item.itemId) {
            popView(true)
            return true
        }

        return super.onOptionsItemSelected(item)
    }

    override fun onBackPressed() {
        if (!popView( false)) super.onBackPressed()
    }

    fun showToast(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
    }

    private fun exitApp() {
        setResult(0)
        finish()
    }

    private fun fatalError(msg: String) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.app_name))
            .setMessage(msg)
            .setIcon(android.R.drawable.stat_notify_error)
            .setCancelable(false)
            .setPositiveButton("OK") { _, _ -> exitApp() }
            .show()
    }

    private fun initApp() {
        try {
            System.loadLibrary("opencv_java4")
            System.loadLibrary("timelapse")
        } catch (e: Exception) {
            fatalError("Failed to initialize OpenCV")
        }

        setContentView(R.layout.activity_main)
        MainFragment.show(this)
    }
}