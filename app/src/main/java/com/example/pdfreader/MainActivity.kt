package com.example.pdfreader

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : Activity() {

    companion object {
        private const val REQUEST_OPEN_PDF = 1001
        private const val PREFS_NAME = "pdf_reader_preferences"
        private const val RECENT_FILES_KEY = "recent_files"
        private const val MAX_RECENT_FILES = 10
    }

    private lateinit var root: FrameLayout
    private lateinit var drawer: ScrollView
    private lateinit var drawerContent: LinearLayout
    private lateinit var drawerScrim: View
    private lateinit var pageView: PdfPageView
    private lateinit var titleView: TextView
    private lateinit var pageCounterView: TextView

    private var fileDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null
    private var currentUri: Uri? = null
    private var currentFileName: String? = null
    private var currentPage = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createInterface()
        handleIncomingIntent(intent)
    }


    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        closeCurrentPdf()
        super.onDestroy()
    }

    private fun createInterface() {
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(245, 245, 245))
        }

        val mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(8), 0, dp(12), 0)
        }

        val menuButton = Button(this).apply {
            text = "☰"
            textSize = 22f
            contentDescription = "Открыть меню"
            setOnClickListener { showDrawer() }
        }
        toolbar.addView(
            menuButton,
            LinearLayout.LayoutParams(dp(56), dp(56))
        )

        titleView = TextView(this).apply {
            text = "PDF Reader"
            textSize = 18f
            setTextColor(Color.BLACK)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        toolbar.addView(
            titleView,
            LinearLayout.LayoutParams(0, dp(56), 1f)
        )

        pageCounterView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.DKGRAY)
        }
        toolbar.addView(pageCounterView)

        mainLayout.addView(
            toolbar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(56)
            )
        )

        pageView = PdfPageView(this).apply {
            setBackgroundColor(Color.rgb(235, 235, 235))
            onSwipe = { direction ->
                when (direction) {
                    SwipeDirection.NEXT_PAGE -> showPage(currentPage + 1)
                    SwipeDirection.PREVIOUS_PAGE -> showPage(currentPage - 1)
                    SwipeDirection.NEXT_FILE -> openAdjacentRecentFile(1)
                    SwipeDirection.PREVIOUS_FILE -> openAdjacentRecentFile(-1)
                }
            }
            onAvailableSizeChanged = { _, _ ->
    renderCurrentPage()
            }
        }

        mainLayout.addView(
            pageView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        root.addView(
            mainLayout,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        drawerScrim = View(this).apply {
            setBackgroundColor(0x66000000)
            visibility = View.GONE
            setOnClickListener { hideDrawer() }
        }
        root.addView(
            drawerScrim,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        drawerContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(Color.WHITE)
        }

        drawer = ScrollView(this).apply {
    visibility = View.GONE
    isFillViewport = true
    addView(
        drawerContent,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    )
        }
        
        val drawerWidth = min(dp(320), resources.displayMetrics.widthPixels)
        root.addView(
            drawer,
            FrameLayout.LayoutParams(
                drawerWidth,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.START
            )
        )

        setContentView(root)
        
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
    val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
    view.setPadding(
        systemBars.left,
        systemBars.top,
        systemBars.right,
        systemBars.bottom
    )
    insets
        }
        
        refreshDrawer()
        updatePageCounter()
    }

    private fun refreshDrawer() {
        drawerContent.removeAllViews()

        addDrawerHeading("Меню")
        addDrawerButton("Открыть файл") {
            hideDrawer()
            launchPdfPicker()
        }
        addDrawerButton("Закрыть файл") {
            hideDrawer()
            closeCurrentPdf()
        }
        addDrawerButton("Выход из приложения") {
            finishAffinity()
        }

        addDrawerHeading("Последние файлы")
        val recentFiles = getRecentFiles()

        if (recentFiles.isEmpty()) {
            addDrawerText("Здесь появятся недавно открытые PDF-файлы.")
        } else {
            recentFiles.forEach { uri ->
                val name = getDisplayName(uri)
                addDrawerButton(name) {
                    hideDrawer()
                    openPdf(uri, addToRecent = true)
                }
            }
        }

        addDrawerHeading("Оглавление и закладки")
        addDrawerText(
            "Встроенный просмотрщик пока не получает оглавление и закладки из PDF."
        )
    }

    private fun addDrawerHeading(text: String) {
        val heading = TextView(this).apply {
            this.text = text
            textSize = 18f
            setTextColor(Color.BLACK)
            setPadding(0, dp(16), 0, dp(8))
        }
        drawerContent.addView(heading)
    }

    private fun addDrawerText(text: String) {
        val view = TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        drawerContent.addView(view)
    }

    private fun addDrawerButton(text: String, action: () -> Unit) {
        val button = Button(this).apply {
            this.text = text
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            isAllCaps = false
            setOnClickListener { action() }
        }
        drawerContent.addView(
            button,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    private fun showDrawer() {
        refreshDrawer()
        drawerScrim.visibility = View.VISIBLE
        drawer.visibility = View.VISIBLE
        drawer.bringToFront()
    }

    private fun hideDrawer() {
        drawer.visibility = View.GONE
        drawerScrim.visibility = View.GONE
    }

    private fun launchPdfPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/pdf"
        }

        try {
            startActivityForResult(intent, REQUEST_OPEN_PDF)
        } catch (exception: Exception) {
            showMessage("Не удалось открыть системный диспетчер файлов.")
        }
    }

    @Deprecated("Используется для совместимости с базовой Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == REQUEST_OPEN_PDF && resultCode == RESULT_OK) {
            val uri = data?.data ?: return

            val takeFlags = data.flags and
                (Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

            try {
                contentResolver.takePersistableUriPermission(uri, takeFlags)
            } catch (_: SecurityException) {
                // Некоторые приложения-поставщики файлов не выдают постоянное разрешение.
            } catch (_: IllegalArgumentException) {
                // Источник файла может не поддерживать постоянные разрешения.
            }

            openPdf(uri, addToRecent = true)
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri ->
                openPdf(uri, addToRecent = true)
            }
        }
    }

    private fun openPdf(uri: Uri, addToRecent: Boolean) {
        closeCurrentPdf()

        try {
            val descriptor = contentResolver.openFileDescriptor(uri, "r")
                ?: throw IOException("Не удалось открыть файл")

            val renderer = PdfRenderer(descriptor)

            if (renderer.pageCount <= 0) {
                renderer.close()
                descriptor.close()
                throw IOException("В PDF нет страниц")
            }

            fileDescriptor = descriptor
            pdfRenderer = renderer
            currentUri = uri
            currentFileName = getDisplayName(uri)
            currentPage = 0

            titleView.text = currentFileName ?: "PDF Reader"

            if (addToRecent) {
                rememberRecentFile(uri)
            }

            refreshDrawer()
            updatePageCounter()
            renderCurrentPage()
        } catch (exception: Exception) {
            closeCurrentPdf()
            titleView.text = "PDF Reader"
            updatePageCounter()
            pageView.setBitmap(null)
            showMessage("Не удалось открыть PDF: ${exception.message ?: "ошибка файла"}")
        }
    }

    private fun closeCurrentPdf() {
        pageView.setBitmap(null)

        try {
            pdfRenderer?.close()
        } catch (_: Exception) {
        }

        try {
            fileDescriptor?.close()
        } catch (_: Exception) {
        }

        pdfRenderer = null
        fileDescriptor = null
        currentUri = null
        currentFileName = null
        currentPage = 0

        if (::titleView.isInitialized) {
            titleView.text = "PDF Reader"
        }

        if (::pageCounterView.isInitialized) {
            updatePageCounter()
        }

        if (::drawerContent.isInitialized) {
            refreshDrawer()
        }
    }

    private fun showPage(pageIndex: Int) {
        val renderer = pdfRenderer ?: return

        if (pageIndex !in 0 until renderer.pageCount) {
            return
        }

        currentPage = pageIndex
        updatePageCounter()
        renderCurrentPage()
    }

    private fun renderCurrentPage() {
        val renderer = pdfRenderer ?: return

        if (!::pageView.isInitialized) return
        if (pageView.width <= 0 || pageView.height <= 0) return
        if (currentPage !in 0 until renderer.pageCount) return

        try {
            val page = renderer.openPage(currentPage)
            val fitScale = min(
                pageView.width.toFloat() / page.width.toFloat(),
                pageView.height.toFloat() / page.height.toFloat()
            ).coerceAtLeast(0.1f)

            val bitmapWidth = max(1, (page.width * fitScale).toInt())
            val bitmapHeight = max(1, (page.height * fitScale).toInt())

            val bitmap = Bitmap.createBitmap(
                bitmapWidth,
                bitmapHeight,
                Bitmap.Config.ARGB_8888
            )

            bitmap.eraseColor(Color.WHITE)
            page.render(
                bitmap,
                null,
                null,
                PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
            )
            page.close()

            pageView.setBitmap(bitmap)
            updatePageCounter()
        } catch (exception: Exception) {
            showMessage("Не удалось отобразить страницу PDF.")
        }
    }

    private fun updatePageCounter() {
        val renderer = pdfRenderer
        pageCounterView.text = if (renderer == null) {
            ""
        } else {
            "${currentPage + 1} / ${renderer.pageCount}"
        }
    }

    private fun getRecentFiles(): List<Uri> {
        val stored = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getStringSet(RECENT_FILES_KEY, emptySet())
            .orEmpty()

        return stored.mapNotNull { value ->
            try {
                Uri.parse(value)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun rememberRecentFile(uri: Uri) {
        val files = LinkedHashSet<String>()
        files.add(uri.toString())

        getRecentFiles().forEach { recentUri ->
            if (files.size < MAX_RECENT_FILES) {
                files.add(recentUri.toString())
            }
        }

        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putStringSet(RECENT_FILES_KEY, files)
            .apply()

        refreshDrawer()
    }

    private fun getDisplayName(uri: Uri): String {
        if (uri.scheme == "file") {
            return uri.lastPathSegment ?: "PDF-файл"
        }

        return try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) {
                        cursor.getString(index)?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                } else {
                    null
                }
            } ?: uri.lastPathSegment ?: "PDF-файл"
        } catch (_: Exception) {
            uri.lastPathSegment ?: "PDF-файл"
        }
    }

    /**
     * Свайп влево открывает следующий файл в списке недавних,
     * свайп вправо — предыдущий.
     */
    private fun openAdjacentRecentFile(offset: Int) {
        val current = currentUri ?: return
        val recent = getRecentFiles()
        val currentIndex = recent.indexOfFirst { it.toString() == current.toString() }

        if (currentIndex < 0) return

        val targetIndex = currentIndex + offset
        if (targetIndex !in recent.indices) return

        openPdf(recent[targetIndex], addToRecent = false)
    }

    private fun showMessage(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private enum class SwipeDirection {
    NEXT_PAGE,
    PREVIOUS_PAGE,
    NEXT_FILE,
    PREVIOUS_FILE
}

    private class PdfPageView(context: Context) : View(context) {

    private var pageBitmap: Bitmap? = null

    var onSwipe: ((SwipeDirection) -> Unit)? = null
    var onAvailableSizeChanged: ((Int, Int) -> Unit)? = null

    private var zoom = 1f
    private var offsetX = 0f
    private var offsetY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    private var lastPinchDistance = 0f
    private var scaledDuringGesture = false

    private val minZoom = 1f
    private val maxZoom = 5f

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val backgroundPaint = Paint().apply {
        color = Color.WHITE
    }

    fun setBitmap(bitmap: Bitmap?) {
        pageBitmap = bitmap
        resetZoom()
        invalidate()
    }

    private fun resetZoom() {
        zoom = 1f
        offsetX = 0f
        offsetY = 0f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        canvas.drawColor(Color.LTGRAY)

        val bitmap = pageBitmap ?: return
        if (width == 0 || height == 0) return

        // Страница вписывается в ширину элемента и сохраняет пропорции.
        val baseScale = width.toFloat() / bitmap.width
        val drawWidth = bitmap.width * baseScale
        val drawHeight = bitmap.height * baseScale

        val left = (width - drawWidth) / 2f
        val top = (height - drawHeight) / 2f

        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(zoom, zoom, width / 2f, height / 2f)

        val destination = RectF(left, top, left + drawWidth, top + drawHeight)
        canvas.drawBitmap(bitmap, null, destination, bitmapPaint)

        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
    val swipeThreshold = dp(60f)

    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            lastTouchX = event.x
            lastTouchY = event.y
            scaledDuringGesture = false
            lastPinchDistance = 0f

            parent?.requestDisallowInterceptTouchEvent(false)
            return true
        }

        MotionEvent.ACTION_POINTER_DOWN -> {
            if (event.pointerCount >= 2) {
                lastPinchDistance = pointerDistance(event)
                scaledDuringGesture = true
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            return true
        }

        MotionEvent.ACTION_MOVE -> {
            if (event.pointerCount >= 2) {
                val newDistance = pointerDistance(event)

                if (lastPinchDistance > 0f && newDistance > 0f) {
                    val factor = newDistance / lastPinchDistance
                    zoom = (zoom * factor).coerceIn(minZoom, maxZoom)
                    invalidate()
                }

                lastPinchDistance = newDistance
                scaledDuringGesture = true
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            return true
        }

        MotionEvent.ACTION_POINTER_UP -> {
            lastPinchDistance = 0f
            parent?.requestDisallowInterceptTouchEvent(false)
            return true
        }

        MotionEvent.ACTION_UP -> {
            if (!scaledDuringGesture && event.pointerCount == 1) {
                val deltaX = event.x - lastTouchX
                val deltaY = event.y - lastTouchY

                if (kotlin.math.abs(deltaX) >= swipeThreshold ||
                    kotlin.math.abs(deltaY) >= swipeThreshold
                ) {
                    // Для более выраженного направления выбираем горизонтальный или вертикальный свайп.
                    if (kotlin.math.abs(deltaX) > kotlin.math.abs(deltaY)) {
                        onSwipe?.invoke(
                            if (deltaX < 0) SwipeDirection.NEXT_PAGE
                            else SwipeDirection.PREVIOUS_PAGE
                        )
                    } else {
                        onSwipe?.invoke(
                            if (deltaY < 0) SwipeDirection.NEXT_FILE
                            else SwipeDirection.PREVIOUS_FILE
                        )
                    }
                }
            }

            lastPinchDistance = 0f
            parent?.requestDisallowInterceptTouchEvent(false)
            performClick()
            return true
        }

        MotionEvent.ACTION_CANCEL -> {
            lastPinchDistance = 0f
            parent?.requestDisallowInterceptTouchEvent(false)
            return true
        }
    }

    return true
    }

    private fun dp(value: Float): Float =
    value * resources.displayMetrics.density
        
    private fun pointerDistance(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 0f

        val dx = event.getX(0) - event.getX(1)
        val dy = event.getY(0) - event.getY(1)
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
}
