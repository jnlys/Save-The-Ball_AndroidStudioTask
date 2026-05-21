package com.example.savetheballgame

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView

data class Ball(
    var x: Float = 0f,
    var y: Float = 0f,
    var speedX: Float = 0f,
    var speedY: Float = 0f,
    var directionY: Float = 1f
)

enum class GameState {
    MENU, PLAYING, PAUSED, ABOUT, GAME_OVER
}

class GameView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, Runnable {

    private var gameThread: Thread? = null
    @Volatile private var isPlaying = false
    private var lastFrameTime: Long = 0
    private var currentState = GameState.MENU

    // Design Rendering Paints
    private val paintBall = Paint().apply { isAntiAlias = true }
    private val paintPaddle = Paint().apply { isAntiAlias = true }
    private val paintArenaFrame = Paint().apply {
        color = Color.parseColor("#1F2937")
        style = Paint.Style.STROKE
        strokeWidth = 8f
        isAntiAlias = true
    }
    private val paintButton = Paint().apply { isAntiAlias = true }
    private val paintText = Paint().apply {
        color = Color.WHITE
        isFakeBoldText = true
        isAntiAlias = true
    }

    private val paintPauseIcon = Paint().apply {
        color = Color.parseColor("#00F0FF")
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    // Dynamic Engine Configuration Limits
    private val ballRadius = 26f
    private val baseSpeedY = 900f
    private var speedMultiplier = 1.0f

    private val activeBalls = mutableListOf<Ball>()
    private var lastSpawnScore = 0

    // Paddle Configuration
    private var paddleX = 0f
    private var paddleY = 0f
    private var paddleWidth = 240f
    private var paddleHeight = 36f
    private val paddleRect = RectF()

    // Bounded Layout Boxes
    private val arenaRect = RectF()
    private val padding = 35f

    // Interactive UI Component Rectangles
    private val menuPlayBtn = RectF()
    private val menuAboutBtn = RectF()
    private val menuExitBtn = RectF()
    private val aboutBackBtn = RectF()

    // Unified Pause / Game Over Menu Button Layout Tracks
    private val primaryActionBtn = RectF() // Reused for "Resume" and "Play Again"
    private val exitToMenuBtn = RectF()    // Reused for overlay exits
    private val pauseBtnRect = RectF()

    private var score = 0
    private var screenWidth = 0
    private var screenHeight = 0

    // OPTIMIZATION CACHE: Pre-built configurations to stop GC allocation lag
    private var paddleShader: LinearGradient? = null
    private var buttonShader: LinearGradient? = null
    private var menuPlayShader: LinearGradient? = null
    private var accentShader: LinearGradient? = null
    private val playIconPath = Path()

    private val ballColors = intArrayOf(Color.parseColor("#FF007F"), Color.parseColor("#FF758C"))
    private val paddleColorStart = Color.parseColor("#00F0FF")
    private val paddleColorEnd = Color.parseColor("#7000FF")

    init {
        holder.addCallback(this)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        screenWidth = width
        screenHeight = height

        arenaRect.set(padding, 110f, screenWidth - padding, screenHeight - 60f)

        paddleX = (screenWidth / 2f) - (paddleWidth / 2f)
        paddleY = arenaRect.bottom - paddleHeight - 20f

        // Pause Button Position (Top Right Corner)
        val pauseW = 80f
        val pauseH = 70f
        pauseBtnRect.set(
            arenaRect.right - pauseW - 20f,
            arenaRect.top + 15f,
            arenaRect.right - 20f,
            arenaRect.top + 15f + pauseH
        )

        // Main Menu Buttons Coordinates
        val mBtnW = 380f
        val mBtnH = 100f
        val centerX = screenWidth / 2f
        val centerY = screenHeight / 2f

        menuPlayBtn.set(centerX - (mBtnW / 2f), centerY - 40f, centerX + (mBtnW / 2f), centerY - 40f + mBtnH)
        menuAboutBtn.set(centerX - (mBtnW / 2f), centerY + 80f, centerX + (mBtnW / 2f), centerY + 80f + mBtnH)
        menuExitBtn.set(centerX - (mBtnW / 2f), centerY + 200f, centerX + (mBtnW / 2f), centerY + 200f + mBtnH)

        aboutBackBtn.set(centerX - 150f, centerY + 180f, centerX + 150f, centerY + 180f + mBtnH)

        // --- CHANGED: Standardized Dual-Button Overlay Positions (Shared by Pause & Game Over) ---
        val overlayBtnW = 400f
        val overlayBtnH = 110f
        primaryActionBtn.set(centerX - (overlayBtnW / 2f), centerY + 20f, centerX + (overlayBtnW / 2f), centerY + 20f + overlayBtnH)
        exitToMenuBtn.set(centerX - (overlayBtnW / 2f), centerY + 150f, centerX + (overlayBtnW / 2f), centerY + 150f + overlayBtnH)

        // Precompiled Global Shaders
        buttonShader = LinearGradient(
            primaryActionBtn.left, primaryActionBtn.top, primaryActionBtn.right, primaryActionBtn.top,
            Color.parseColor("#00F0FF"), Color.parseColor("#0072FF"), Shader.TileMode.CLAMP
        )
        menuPlayShader = LinearGradient(
            menuPlayBtn.left, menuPlayBtn.top, menuPlayBtn.right, menuPlayBtn.top,
            Color.parseColor("#FF007F"), Color.parseColor("#FF758C"), Shader.TileMode.CLAMP
        )
        accentShader = LinearGradient(
            menuAboutBtn.left, menuAboutBtn.top, menuAboutBtn.right, menuAboutBtn.top,
            Color.parseColor("#1F2937"), Color.parseColor("#374151"), Shader.TileMode.CLAMP
        )

        resetGameSession()
        currentState = GameState.MENU
        resumeGame()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
    override fun surfaceDestroyed(holder: SurfaceHolder) { pauseGame() }

    override fun run() {
        lastFrameTime = System.nanoTime()
        while (isPlaying) {
            if (!holder.surface.isValid) continue

            val currentNano = System.nanoTime()
            val deltaTime = (currentNano - lastFrameTime) / 1_000_000_000f
            lastFrameTime = currentNano

            val safeDelta = deltaTime.coerceAtMost(0.03f)

            if (currentState == GameState.PLAYING) {
                updatePhysics(safeDelta)
            }

            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas()
                if (canvas != null) {
                    drawGame(canvas)
                }
            } finally {
                if (canvas != null) {
                    holder.unlockCanvasAndPost(canvas)
                }
            }
        }
    }

    private fun updatePhysics(dt: Float) {
        if (activeBalls.size < 3 && score >= 20 && (score - lastSpawnScore) >= 20) {
            spawnExtraBall()
            lastSpawnScore = score
        }

        val iterator = activeBalls.iterator()
        while (iterator.hasNext()) {
            val ball = iterator.next()
            val calculatedSpeedY = baseSpeedY * speedMultiplier * ball.directionY

            ball.y += calculatedSpeedY * dt
            ball.x += ball.speedX * dt

            if (ball.x - ballRadius <= arenaRect.left) {
                ball.x = arenaRect.left + ballRadius
                ball.speedX = -ball.speedX
            } else if (ball.x + ballRadius >= arenaRect.right) {
                ball.x = arenaRect.right - ballRadius
                ball.speedX = -ball.speedX
            }

            if (ball.y - ballRadius <= arenaRect.top) {
                ball.y = arenaRect.top + ballRadius
                ball.directionY = 1f
            }

            if (ball.y + ballRadius >= paddleY && ball.y - ballRadius <= paddleY + paddleHeight) {
                if (ball.x + ballRadius >= paddleX && ball.x - ballRadius <= paddleX + paddleWidth) {
                    val paddleCenter = paddleX + (paddleWidth / 2f)
                    val relativeHitPosition = (ball.x - paddleCenter) / (paddleWidth / 2f)

                    ball.speedX = relativeHitPosition * 650f
                    ball.directionY = -1f
                    ball.y = paddleY - ballRadius
                    score++
                    speedMultiplier += 0.02f
                }
            }

            if (ball.y - ballRadius > arenaRect.bottom) {
                iterator.remove()
            }
        }

        if (activeBalls.isEmpty()) {
            currentState = GameState.GAME_OVER
        }
    }

    private fun spawnExtraBall() {
        val newBall = Ball(
            x = arenaRect.left + (arenaRect.width() / 2f),
            y = arenaRect.top + 100f,
            speedX = if (Math.random() > 0.5) 280f else -280f,
            speedY = baseSpeedY,
            directionY = 1f
        )
        activeBalls.add(newBall)
    }

    private fun resetGameSession() {
        score = 0
        speedMultiplier = 1.0f
        lastSpawnScore = 0
        activeBalls.clear()
        spawnExtraBall()
    }

    private fun drawGame(canvas: Canvas) {
        canvas.drawColor(Color.parseColor("#0D1117"))

        when (currentState) {
            GameState.MENU -> drawMainMenu(canvas)
            GameState.ABOUT -> drawAboutScreen(canvas)
            GameState.PLAYING -> drawGameplay(canvas)
            GameState.PAUSED -> drawPauseOverlay(canvas)
            GameState.GAME_OVER -> drawGameOverScreen(canvas)
        }
    }

    private fun drawMainMenu(canvas: Canvas) {
        paintText.textAlign = Paint.Align.CENTER

        paintText.color = Color.parseColor("#00F0FF")
        paintText.textSize = 85f
        canvas.drawText("SAVE THE BALL", screenWidth / 2f, (screenHeight / 2f) - 120f, paintText)

        // PLAY Button
        paintButton.shader = menuPlayShader
        canvas.drawRoundRect(menuPlayBtn, 24f, 24f, paintButton)
        paintText.color = Color.WHITE
        paintText.textSize = 42f
        canvas.drawText("PLAY GAME", menuPlayBtn.centerX(), menuPlayBtn.centerY() + 15f, paintText)

        // ABOUT Button
        paintButton.shader = accentShader
        canvas.drawRoundRect(menuAboutBtn, 24f, 24f, paintButton)
        paintText.color = Color.parseColor("#9CA3AF")
        canvas.drawText("ABOUT", menuAboutBtn.centerX(), menuAboutBtn.centerY() + 15f, paintText)

        // EXIT Button
        canvas.drawRoundRect(menuExitBtn, 24f, 24f, paintButton)
        paintText.color = Color.parseColor("#EF4444")
        canvas.drawText("EXIT", menuExitBtn.centerX(), menuExitBtn.centerY() + 15f, paintText)
    }

    private fun drawAboutScreen(canvas: Canvas) {
        paintText.textAlign = Paint.Align.CENTER

        paintText.color = Color.parseColor("#FF007F")
        paintText.textSize = 70f
        canvas.drawText("ABOUT THE GAME", screenWidth / 2f, (screenHeight / 2f) - 130f, paintText)

        paintText.color = Color.WHITE
        paintText.textSize = 34f
        canvas.drawText("AOS: Android Studio Task (Game)   -   BSIT-IS", screenWidth / 2f, (screenHeight / 2f) - 30f, paintText)
        canvas.drawText("Submitted by: Maypa, Joshly Nicole D.", screenWidth / 2f, (screenHeight / 2f) + 25f, paintText)

        paintButton.shader = buttonShader
        canvas.drawRoundRect(aboutBackBtn, 24f, 24f, paintButton)
        paintText.color = Color.WHITE
        paintText.textSize = 38f
        canvas.drawText("BACK TO MENU", aboutBackBtn.centerX(), aboutBackBtn.centerY() + 14f, paintText)
    }

    private fun drawGameplay(canvas: Canvas) {
        canvas.drawRoundRect(arenaRect, 32f, 32f, paintArenaFrame)

        for (i in 0 until activeBalls.size) {
            val ball = activeBalls[i]
            paintBall.shader = LinearGradient(
                ball.x - ballRadius, ball.y - ballRadius, ball.x + ballRadius, ball.y + ballRadius,
                ballColors, null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(ball.x, ball.y, ballRadius, paintBall)
        }

        paddleShader = LinearGradient(
            paddleX, paddleY, paddleX + paddleWidth, paddleY,
            paddleColorStart, paddleColorEnd, Shader.TileMode.CLAMP
        )
        paintPaddle.shader = paddleShader
        paddleRect.set(paddleX, paddleY, paddleX + paddleWidth, paddleY + paddleHeight)
        canvas.drawRoundRect(paddleRect, 18f, 18f, paintPaddle)

        paintText.color = Color.WHITE
        paintText.textSize = 45f
        paintText.textAlign = Paint.Align.LEFT
        canvas.drawText("SCORE: $score", arenaRect.left + 40f, arenaRect.top + 65f, paintText)

        paintText.color = Color.parseColor("#809CA3AF")
        paintText.textSize = 34f
        canvas.drawText("BALLS: ${activeBalls.size}/3", arenaRect.left + 40f, arenaRect.top + 110f, paintText)

        // Draw Standard Live Play Pause Bars
        val barWidth = 12f
        val barHeight = 40f
        val spacing = 14f
        val startLeft = pauseBtnRect.centerX() - (barWidth + (spacing / 2f))
        canvas.drawRoundRect(startLeft, pauseBtnRect.top + 15f, startLeft + barWidth, pauseBtnRect.top + 15f + barHeight, 6f, 6f, paintPauseIcon)
        val secondLeft = pauseBtnRect.centerX() + (spacing / 2f)
        canvas.drawRoundRect(secondLeft, pauseBtnRect.top + 15f, secondLeft + barWidth, pauseBtnRect.top + 15f + barHeight, 6f, 6f, paintPauseIcon)
    }

    // --- CHANGED: Completely Reworked Pause Screen to Include Menu Exits ---
    private fun drawPauseOverlay(canvas: Canvas) {
        drawGameplay(canvas) // Render running state dim background behind overlay sheet
        canvas.drawARGB(165, 10, 12, 22)
        paintText.textAlign = Paint.Align.CENTER

        paintText.color = Color.parseColor("#00F0FF")
        paintText.textSize = 85f
        canvas.drawText("GAME PAUSED", screenWidth / 2f, (screenHeight / 2f) - 90f, paintText)

        // RESUME Button
        paintButton.shader = buttonShader
        canvas.drawRoundRect(primaryActionBtn, 24f, 24f, paintButton)
        paintText.color = Color.WHITE
        paintText.textSize = 40f
        canvas.drawText("RESUME GAME", primaryActionBtn.centerX(), primaryActionBtn.centerY() + 14f, paintText)

        // EXIT TO MENU Button
        paintButton.shader = accentShader
        canvas.drawRoundRect(exitToMenuBtn, 24f, 24f, paintButton)
        paintText.color = Color.parseColor("#9CA3AF")
        canvas.drawText("EXIT TO MENU", exitToMenuBtn.centerX(), exitToMenuBtn.centerY() + 14f, paintText)
    }

    // --- CHANGED: Reworked Game Over Screen for Consistent Styling ---
    private fun drawGameOverScreen(canvas: Canvas) {
        canvas.drawARGB(225, 10, 12, 22)
        paintText.textAlign = Paint.Align.CENTER

        paintText.color = Color.parseColor("#FF0055")
        paintText.textSize = 90f
        canvas.drawText("GAME OVER", screenWidth / 2f, (screenHeight / 2f) - 110f, paintText)

        paintText.color = Color.WHITE
        paintText.textSize = 52f
        canvas.drawText("FINAL SCORE: $score", screenWidth / 2f, (screenHeight / 2f) - 15f, paintText)

        // PLAY AGAIN Button
        paintButton.shader = buttonShader
        canvas.drawRoundRect(primaryActionBtn, 24f, 24f, paintButton)
        paintText.color = Color.WHITE
        paintText.textSize = 40f
        canvas.drawText("PLAY AGAIN", primaryActionBtn.centerX(), primaryActionBtn.centerY() + 14f, paintText)

        // EXIT TO MENU Button
        paintButton.shader = accentShader
        canvas.drawRoundRect(exitToMenuBtn, 24f, 24f, paintButton)
        paintText.color = Color.parseColor("#9CA3AF")
        canvas.drawText("EXIT TO MENU", exitToMenuBtn.centerX(), exitToMenuBtn.centerY() + 14f, paintText)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val touchX = event.x
        val touchY = event.y

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                performClick()

                when (currentState) {
                    GameState.MENU -> {
                        if (menuPlayBtn.contains(touchX, touchY)) {
                            resetGameSession()
                            currentState = GameState.PLAYING
                        } else if (menuAboutBtn.contains(touchX, touchY)) {
                            currentState = GameState.ABOUT
                        } else if (menuExitBtn.contains(touchX, touchY)) {
                            (context as? Activity)?.finish()
                        }
                    }
                    GameState.ABOUT -> {
                        if (aboutBackBtn.contains(touchX, touchY)) {
                            currentState = GameState.MENU
                        }
                    }
                    GameState.PLAYING -> {
                        if (pauseBtnRect.contains(touchX, touchY)) {
                            currentState = GameState.PAUSED
                        }
                    }
                    // --- CHANGED: Added structural click tracking for handling double state menu options ---
                    GameState.PAUSED -> {
                        if (primaryActionBtn.contains(touchX, touchY) || pauseBtnRect.contains(touchX, touchY)) {
                            currentState = GameState.PLAYING
                        } else if (exitToMenuBtn.contains(touchX, touchY)) {
                            currentState = GameState.MENU
                        }
                    }
                    GameState.GAME_OVER -> {
                        if (primaryActionBtn.contains(touchX, touchY)) {
                            resetGameSession()
                            currentState = GameState.PLAYING
                        } else if (exitToMenuBtn.contains(touchX, touchY)) {
                            currentState = GameState.MENU
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (currentState == GameState.PLAYING) {
                    paddleX = touchX - (paddleWidth / 2f)
                    if (paddleX < arenaRect.left + 15f) paddleX = arenaRect.left + 15f
                    if (paddleX + paddleWidth > arenaRect.right - 15f) paddleX = arenaRect.right - paddleWidth - 15f
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    fun pauseGame() {
        isPlaying = false
        try {
            gameThread?.join()
            gameThread = null
        } catch (e: InterruptedException) {
            e.printStackTrace()
        }
    }

    fun resumeGame() {
        if (!isPlaying) {
            isPlaying = true
            lastFrameTime = System.nanoTime()
            gameThread = Thread(this)
            gameThread?.start()
        }
    }
}