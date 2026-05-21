package com.example.savetheballgame
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private var gameView: GameView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Initialize the custom GameView
        gameView = GameView(this)

        // Set the Content View directly to our game engine view
        setContentView(gameView)
    }

    override fun onPause() {
        super.onPause()
        // Standard cleanup if user leaves the app unexpectedly
        gameView?.surfaceDestroyed(gameView!!.holder)
    }
}