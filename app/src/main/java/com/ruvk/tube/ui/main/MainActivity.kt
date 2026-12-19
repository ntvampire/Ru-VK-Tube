package com.ruvk.tube.ui.main

import android.Manifest
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.app.SearchManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.ViewParent
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.ruvk.tube.BuildConfig
import com.ruvk.tube.R
import com.ruvk.tube.RuVkTubeApp
import com.ruvk.tube.channels.TvChannelsManager
import com.ruvk.tube.data.local.AppPreferences
import com.ruvk.tube.data.update.UpdateInfo
import com.ruvk.tube.data.update.UpdateManager
import com.ruvk.tube.domain.models.MediaItem
import com.ruvk.tube.domain.models.MediaType
import com.ruvk.tube.ui.details.DetailsActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : FragmentActivity() {

    private lateinit var heroBackdrop: ImageView
    private lateinit var posterGridView: androidx.leanback.widget.HorizontalGridView
    private lateinit var loadingProgress: ProgressBar
    private lateinit var emptyText: TextView

    // Экран Настроек
    private lateinit var settingsContainer: ScrollView
    private lateinit var infoContainer: View
    private lateinit var cardSettingApiKey: View
    private lateinit var txtApiKeyStatus: TextView
    private lateinit var cardSettingClearHistory: View
    private lateinit var cardSettingClearFavorites: View
    private lateinit var cardSettingAudioCompression: View
    private lateinit var txtAudioCompressionStatus: TextView
    private lateinit var cardSettingTvChannels: View
    private lateinit var cardSettingUpdate: View
    private lateinit var txtVersionInfo: TextView
    private lateinit var progressUpdateDownload: ProgressBar

    // Поиск по каталогу
    private lateinit var searchContainer: LinearLayout
    private lateinit var searchEditText: EditText
    private lateinit var searchMicBtn: ImageView
    private lateinit var searchClearBtn: ImageView
    private var searchJob: Job? = null
    private var currentFeedJob: Job? = null

    // Голосовой ввод в поиске
    private var speechRecognizer: SpeechRecognizer? = null
    private var isVoiceListening = false

    // Бесконечная пагинация
    private var currentPage: Int = 1
    private var isLoadingNextPage: Boolean = false
    private var canLoadMore: Boolean = true

    // Боковое меню (NUM-style)
    private lateinit var sideMenuContainer: LinearLayout
    private lateinit var menuAppTitle: TextView
    private lateinit var sideMenuRecycler: RecyclerView
    private lateinit var sideMenuAdapter: NumSideMenuAdapter
    private var isMenuExpanded = false

    // Элементы информационного блока (Spotlight)
    private lateinit var sectionHeader: TextView
    private lateinit var heroTitle: TextView
    private lateinit var badgeWatchProgress: TextView
    private lateinit var badgeAge: TextView
    private lateinit var badgeRating: TextView
    private lateinit var badgeYear: TextView
    private lateinit var badgeCountry: TextView
    private lateinit var badgeRuntime: TextView
    private lateinit var badgeOriginalTitle: TextView
    private lateinit var heroOverview: TextView

    private lateinit var posterAdapter: NumPosterAdapter

    private var currentMediaItem: MediaItem? = null
    private var detailsFetchJob: Job? = null
    private var lastOpenedTmdbId: Long = 0L
    private var lastOpenedPosition: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        setupSideMenu()
        setupPosterGrid()

        val isDetails = isDetailsIntent(intent)
        val searchQuery = extractSearchQuery(intent)

        if (isDetails) {
            val initialCategory = parseTargetCategory(intent) ?: NumCategory.TRENDING
            sideMenuAdapter.setSelected(initialCategory)
            loadCategory(initialCategory)
            launchDetailsFromIntent(intent)
        } else if (!searchQuery.isNullOrBlank()) {
            sideMenuAdapter.setSelected(NumCategory.SEARCH)
            loadCategory(NumCategory.SEARCH)
            searchEditText.setText(searchQuery)
            searchEditText.setSelection(searchQuery.length)
            searchJob?.cancel()
            performSearch(searchQuery)
        } else {
            val initialCategory = parseTargetCategory(intent) ?: NumCategory.TRENDING
            sideMenuAdapter.setSelected(initialCategory)
            loadCategory(initialCategory)
        }

        checkBackgroundUpdate()
        TvChannelsManager.requestChannelsBrowsable(this)
        setupBackNavigation()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent == null) return

        if (isDetailsIntent(intent)) {
            launchDetailsFromIntent(intent)
            return
        }

        val searchQuery = extractSearchQuery(intent)
        if (!searchQuery.isNullOrBlank()) {
            sideMenuAdapter.setSelected(NumCategory.SEARCH)
            loadCategory(NumCategory.SEARCH)
            searchEditText.setText(searchQuery)
            searchEditText.setSelection(searchQuery.length)
            searchJob?.cancel()
            performSearch(searchQuery)
            return
        }
        val category = parseTargetCategory(intent)
        if (category != null) {
            sideMenuAdapter.setSelected(category)
            loadCategory(category)
        }
    }

    private fun isDetailsIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        if (intent.hasExtra(DetailsActivity.EXTRA_MEDIA_ITEM) || intent.getLongExtra(DetailsActivity.EXTRA_MEDIA_ID, 0L) > 0L) {
            return true
        }
        val extraId = intent.getStringExtra("suggest_intent_data_id")
            ?: intent.getStringExtra(SearchManager.EXTRA_DATA_KEY)
        if (extraId?.toLongOrNull() != null && extraId.toLong() > 0L) {
            return true
        }
        val rawUri = intent.dataString ?: intent.getStringExtra(SearchManager.SUGGEST_COLUMN_INTENT_DATA)
        val uri = rawUri?.let { Uri.parse(it) } ?: intent.data
        if (uri != null) {
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            val host = uri.host?.lowercase(Locale.ROOT)
            if (scheme == "ruvk") {
                if (host == "details" || host == "movie" || host == "tv") {
                    return true
                }
                if (!uri.getQueryParameter("tmdbId").isNullOrBlank() || !uri.getQueryParameter("id").isNullOrBlank()) {
                    return true
                }
                if ((host == "movie" || host == "tv") && uri.lastPathSegment?.toLongOrNull() != null) {
                    return true
                }
            }
        }
        return false
    }

    private fun launchDetailsFromIntent(intent: Intent) {
        val detailsIntent = Intent(intent).apply {
            setClass(this@MainActivity, DetailsActivity::class.java)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(detailsIntent)
    }

    private fun extractSearchQuery(intent: Intent?): String? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEARCH -> {
                intent.getStringExtra(SearchManager.QUERY)
                    ?: intent.getStringExtra("query")
            }
            "android.intent.action.WEB_SEARCH" -> {
                intent.getStringExtra("query")
            }
            Intent.ACTION_VIEW -> {
                val uri = intent.data
                if (uri != null) {
                    uri.getQueryParameter("query")
                        ?: uri.getQueryParameter("search_query")
                        ?: uri.getQueryParameter("q")
                } else null
            }
            else -> {
                intent.getStringExtra("query")
                    ?: intent.getStringExtra(SearchManager.QUERY)
            }
        }?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun parseTargetCategory(intent: Intent?): NumCategory? {
        val catName = intent?.getStringExtra(EXTRA_TARGET_CATEGORY) ?: return null
        return try {
            NumCategory.valueOf(catName)
        } catch (_: Exception) {
            null
        }
    }

    private fun initViews() {
        heroBackdrop = findViewById(R.id.hero_backdrop)
        posterGridView = findViewById(R.id.poster_grid_view)
        loadingProgress = findViewById(R.id.loading_progress)
        emptyText = findViewById(R.id.empty_text)

        settingsContainer = findViewById(R.id.settings_container)
        infoContainer = findViewById(R.id.info_container)
        cardSettingApiKey = findViewById(R.id.card_setting_api_key)
        txtApiKeyStatus = findViewById(R.id.txt_api_key_status)
        cardSettingClearHistory = findViewById(R.id.card_setting_clear_history)
        cardSettingClearFavorites = findViewById(R.id.card_setting_clear_favorites)
        cardSettingAudioCompression = findViewById(R.id.card_setting_audio_compression)
        txtAudioCompressionStatus = findViewById(R.id.txt_audio_compression_status)
        cardSettingTvChannels = findViewById(R.id.card_setting_tv_channels)
        cardSettingUpdate = findViewById(R.id.card_setting_update)
        txtVersionInfo = findViewById(R.id.txt_version_info)
        progressUpdateDownload = findViewById(R.id.progress_update_download)

        setupSettingsListeners()

        searchContainer = findViewById(R.id.search_container)
        searchEditText = findViewById(R.id.search_edit_text)
        searchMicBtn = findViewById(R.id.search_mic_btn)
        searchClearBtn = findViewById(R.id.search_clear_btn)

        sideMenuContainer = findViewById(R.id.side_menu_container)
        menuAppTitle = findViewById(R.id.menu_app_title)
        menuAppTitle.text = androidx.core.text.HtmlCompat.fromHtml(
            "<font color=\"#0A82FF\">RuVK</font> <font color=\"#FF3C4B\">Hub</font>",
            androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY
        )
        sideMenuRecycler = findViewById(R.id.side_menu_recycler)

        sectionHeader = findViewById(R.id.section_header)
        heroTitle = findViewById(R.id.hero_title)
        badgeWatchProgress = findViewById(R.id.badge_watch_progress)
        badgeAge = findViewById(R.id.badge_age)
        badgeRating = findViewById(R.id.badge_rating)
        badgeYear = findViewById(R.id.badge_year)
        badgeCountry = findViewById(R.id.badge_country)
        badgeRuntime = findViewById(R.id.badge_runtime)
        badgeOriginalTitle = findViewById(R.id.badge_original_title)
        heroOverview = findViewById(R.id.hero_overview)

        // Настройка навигации строки поиска
        searchEditText.nextFocusLeftId = R.id.side_menu_recycler
        searchEditText.nextFocusDownId = R.id.poster_grid_view

        searchEditText.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (posterAdapter.itemCount == 0) {
                    if (navigateFeedCategory(direction = 1)) {
                        return@setOnKeyListener true
                    }
                }
            }
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT &&
                searchEditText.selectionEnd >= searchEditText.text.length
            ) {
                if (searchMicBtn.requestFocus()) {
                    return@setOnKeyListener true
                }
            }
            false
        }

        searchEditText.nextFocusRightId = R.id.search_mic_btn
        searchMicBtn.nextFocusLeftId = R.id.search_edit_text
        searchMicBtn.nextFocusRightId = R.id.search_mic_btn
        searchMicBtn.nextFocusDownId = R.id.poster_grid_view
        searchMicBtn.setOnClickListener { onVoiceButtonClick() }
        searchMicBtn.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus && isVoiceListening) stopVoiceListening()
        }

        searchClearBtn.nextFocusLeftId = R.id.search_mic_btn
        searchClearBtn.nextFocusDownId = R.id.poster_grid_view
        searchClearBtn.setOnClickListener {
            stopVoiceListening()
            searchEditText.setText("")
            searchEditText.requestFocus()
        }

        searchEditText.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                val query = searchEditText.text.toString().trim()
                if (query.isNotBlank()) {
                    searchJob?.cancel()
                    performSearch(query)
                }
                true
            } else {
                false
            }
        }

        searchEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString()?.trim() ?: ""
                searchClearBtn.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
                searchMicBtn.nextFocusRightId = if (query.isNotEmpty()) R.id.search_clear_btn else R.id.search_mic_btn
                if (sideMenuAdapter.selectedCategory == NumCategory.SEARCH) {
                    searchJob?.cancel()
                    if (query.length >= 2) {
                        searchJob = lifecycleScope.launch {
                            delay(500)
                            performSearch(query)
                        }
                    } else if (query.isEmpty()) {
                        posterAdapter.submitList(emptyList())
                        clearHeroSpotlight()
                        emptyText.text = "Введите название фильма или сериала для поиска"
                        emptyText.visibility = View.VISIBLE
                    }
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        // Настройка HorizontalGridView
        posterGridView.setNumRows(1)

        // Перехват кнопок пульта в HorizontalGridView
        posterGridView.setOnKeyInterceptListener { event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (posterGridView.selectedPosition <= 0) {
                            focusSideMenu()
                            return@setOnKeyInterceptListener true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (sideMenuAdapter.selectedCategory == NumCategory.SEARCH) {
                            if (searchEditText.requestFocus()) {
                                return@setOnKeyInterceptListener true
                            }
                        } else {
                            if (navigateFeedCategory(direction = -1)) {
                                return@setOnKeyInterceptListener true
                            }
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (navigateFeedCategory(direction = 1)) {
                            return@setOnKeyInterceptListener true
                        }
                    }
                }
            }
            false
        }
    }

    private fun setupSideMenu() {
        sideMenuRecycler.layoutManager = LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false)

        sideMenuAdapter = NumSideMenuAdapter(
            onItemSelected = { category ->
                loadCategory(category)
                if (category == NumCategory.SEARCH) {
                    searchEditText.requestFocus()
                } else if (category == NumCategory.SETTINGS) {
                    cardSettingApiKey.post { cardSettingApiKey.requestFocus() }
                }
            },
            onMenuFocusChanged = { _ ->
                // Фокус отслеживается через глобальный слушатель
            },
            onRightNavigate = {
                if (sideMenuAdapter.selectedCategory == NumCategory.SEARCH) {
                    searchEditText.requestFocus()
                } else if (sideMenuAdapter.selectedCategory == NumCategory.SETTINGS) {
                    cardSettingApiKey.requestFocus()
                } else {
                    posterGridView.requestFocus()
                }
            }
        )
        sideMenuRecycler.adapter = sideMenuAdapter

        // Глобальный слушатель фокуса для плавной анимации раскрытия/сворачивания меню
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, newFocus ->
            val hasFocusInMenu = isViewDescendant(newFocus, sideMenuContainer)
            setMenuExpanded(hasFocusInMenu)
        }
    }

    private fun isViewDescendant(view: View?, parent: View): Boolean {
        if (view == null) return false
        if (view == parent) return true
        var current: ViewParent? = view.parent
        while (current != null) {
            if (current == parent) return true
            current = current.parent
        }
        return false
    }

    private fun focusSideMenu() {
        val targetPos = sideMenuAdapter.selectedCategory.ordinal
        val targetHolder = sideMenuRecycler.findViewHolderForAdapterPosition(targetPos)
        val targetView = targetHolder?.itemView
            ?: sideMenuRecycler.layoutManager?.findViewByPosition(targetPos)
            ?: sideMenuRecycler.layoutManager?.findViewByPosition(0)

        if (targetView != null && targetView.requestFocus()) {
            return
        }
        sideMenuRecycler.requestFocus()
    }

    private fun setMenuExpanded(expanded: Boolean) {
        if (isMenuExpanded == expanded) return
        isMenuExpanded = expanded

        val startWidth = sideMenuContainer.width
        val targetWidth = if (expanded) 220.dpToPx() else 68.dpToPx()

        ValueAnimator.ofInt(startWidth, targetWidth).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener { va ->
                val w = va.animatedValue as Int
                sideMenuContainer.layoutParams.width = w
                sideMenuContainer.requestLayout()
            }
            start()
        }

        menuAppTitle.animate().alpha(if (expanded) 1.0f else 0.0f).setDuration(150).start()
        sideMenuAdapter.isExpanded = expanded
    }

    private fun setupPosterGrid() {
        posterAdapter = NumPosterAdapter(
            onItemFocused = { item ->
                updateHeroSpotlight(item)
            },
            onItemClicked = { item ->
                openMovieDetails(item)
            }
        )
        posterGridView.adapter = posterAdapter

        // Пагинация: отслеживаем прокрутку ленты
        posterGridView.setOnChildViewHolderSelectedListener(object : androidx.leanback.widget.OnChildViewHolderSelectedListener() {
            override fun onChildViewHolderSelected(
                parent: RecyclerView,
                viewHolder: RecyclerView.ViewHolder?,
                position: Int,
                subposition: Int
            ) {
                if (position >= 0 && position < posterAdapter.itemCount) {
                    posterAdapter.getItemAt(position)?.let { updateHeroSpotlight(it) }

                    // Бесконечная подгрузка: за 5 карточек до конца списка запрашиваем следующую страницу
                    if (canLoadMore && !isLoadingNextPage && posterAdapter.itemCount >= 10 && position >= posterAdapter.itemCount - 5) {
                        loadNextPage()
                    }
                }
            }
        })
    }

    private val feedCategories = listOf(
        NumCategory.SEARCH,
        NumCategory.TRENDING,
        NumCategory.NEW_RELEASES,
        NumCategory.ON_THE_AIR,
        NumCategory.MOVIES,
        NumCategory.SERIES,
        NumCategory.FAVORITES,
        NumCategory.HISTORY
    )

    private var lastCategoryNavTime = 0L

    private fun navigateFeedCategory(direction: Int): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastCategoryNavTime < 250L) {
            return true
        }
        val currentCategory = sideMenuAdapter.selectedCategory
        val currentIndex = feedCategories.indexOf(currentCategory)
        if (currentIndex == -1) return false

        val targetIndex = currentIndex + direction
        if (targetIndex in feedCategories.indices) {
            lastCategoryNavTime = now
            val targetCategory = feedCategories[targetIndex]
            sideMenuAdapter.setSelected(targetCategory)
            val menuIndex = sideMenuAdapter.items.indexOfFirst { it.category == targetCategory }
            if (menuIndex != -1) {
                sideMenuRecycler.smoothScrollToPosition(menuIndex)
            }
            loadCategory(targetCategory, clearList = false)
            return true
        }
        return false
    }

    private fun loadCategory(
        category: NumCategory,
        preservePosition: Boolean = false,
        clearList: Boolean = true
    ) {
        if (category != NumCategory.SEARCH) {
            stopVoiceListening()
        }
        currentFeedJob?.cancel()
        currentPage = 1
        canLoadMore = true
        isLoadingNextPage = false
        if (!preservePosition) {
            if (clearList) {
                clearHeroSpotlight()
            }
            lastOpenedTmdbId = 0L
            lastOpenedPosition = -1
        }

        if (category == NumCategory.SEARCH) {
            sectionHeader.visibility = View.GONE
            settingsContainer.visibility = View.GONE
            infoContainer.visibility = View.VISIBLE
            posterGridView.visibility = View.VISIBLE
            searchContainer.visibility = View.VISIBLE
            loadingProgress.visibility = View.GONE
            val currentQuery = searchEditText.text.toString().trim()
            if (currentQuery.length >= 2) {
                performSearch(currentQuery)
            } else {
                emptyText.text = "Введите название фильма или сериала для поиска"
                emptyText.visibility = View.VISIBLE
                posterAdapter.submitList(emptyList())
                clearHeroSpotlight()
            }
            searchEditText.post { searchEditText.requestFocus() }
            return
        }

        if (category == NumCategory.SETTINGS) {
            sectionHeader.visibility = View.GONE
            searchContainer.visibility = View.GONE
            infoContainer.visibility = View.GONE
            posterGridView.visibility = View.GONE
            loadingProgress.visibility = View.GONE
            emptyText.visibility = View.GONE
            settingsContainer.visibility = View.VISIBLE
            updateSettingsUi()
            cardSettingApiKey.post { cardSettingApiKey.requestFocus() }
            return
        }

        sectionHeader.visibility = View.VISIBLE
        sectionHeader.text = category.title
        settingsContainer.visibility = View.GONE
        infoContainer.visibility = View.VISIBLE
        posterGridView.visibility = View.VISIBLE
        searchContainer.visibility = View.GONE
        if (!preservePosition) {
            loadingProgress.visibility = View.VISIBLE
            emptyText.visibility = View.GONE
            if (clearList) {
                posterAdapter.submitList(emptyList())
            }
        }

        currentFeedJob = lifecycleScope.launch {
            try {
                val items = withContext(Dispatchers.IO) {
                    when (category) {
                        NumCategory.SEARCH -> emptyList()
                        NumCategory.TRENDING -> RuVkTubeApp.instance.tmdbRepository.getTrending(page = 1)
                        NumCategory.NEW_RELEASES -> RuVkTubeApp.instance.tmdbRepository.getNewDigitalReleases(page = 1)
                        NumCategory.ON_THE_AIR -> RuVkTubeApp.instance.tmdbRepository.getOnTheAirTv(page = 1)
                        NumCategory.MOVIES -> RuVkTubeApp.instance.tmdbRepository.getPopularMovies(page = 1)
                        NumCategory.SERIES -> RuVkTubeApp.instance.tmdbRepository.getPopularTv(page = 1)
                        NumCategory.FAVORITES -> loadFavorites()
                        NumCategory.HISTORY -> loadHistory()
                        NumCategory.SETTINGS -> emptyList()
                    }
                }

                loadingProgress.visibility = View.GONE
                if (items.isNotEmpty()) {
                    emptyText.visibility = View.GONE
                    posterAdapter.submitList(items)

                    val targetPos = if (preservePosition && lastOpenedTmdbId > 0) {
                        val byId = items.indexOfFirst { it.id == lastOpenedTmdbId }
                        if (byId >= 0) byId else (if (lastOpenedPosition in items.indices) lastOpenedPosition else 0)
                    } else if (preservePosition && lastOpenedPosition in items.indices) {
                        lastOpenedPosition
                    } else {
                        0
                    }

                    posterGridView.setSelectedPosition(targetPos)
                    posterGridView.post {
                        posterGridView.setSelectedPosition(targetPos)
                        posterGridView.requestFocus()
                    }
                    updateHeroSpotlight(items[targetPos])
                    if (preservePosition) {
                        lastOpenedTmdbId = 0L
                        lastOpenedPosition = -1
                    }
                } else {
                    emptyText.text = when (category) {
                        NumCategory.FAVORITES -> "В избранном пока ничего нет"
                        NumCategory.HISTORY -> "История просмотров пуста"
                        else -> getString(R.string.no_sources_found)
                    }
                    emptyText.visibility = View.VISIBLE
                    posterAdapter.submitList(emptyList())
                    clearHeroSpotlight()
                    focusSideMenu()
                }
            } catch (e: Exception) {
                loadingProgress.visibility = View.GONE
                emptyText.text = "Не удалось загрузить каталог.\nПроверьте подключение к сети или ключ TMDB в Настройках."
                emptyText.visibility = View.VISIBLE
                posterAdapter.submitList(emptyList())
                clearHeroSpotlight()
                focusSideMenu()
            }
        }
    }

    private fun loadNextPage() {
        val cat = sideMenuAdapter.selectedCategory
        if (cat == NumCategory.FAVORITES || cat == NumCategory.HISTORY || cat == NumCategory.SETTINGS) {
            return
        }

        isLoadingNextPage = true
        val nextPage = currentPage + 1

        lifecycleScope.launch {
            try {
                val newItems = withContext(Dispatchers.IO) {
                    when (cat) {
                        NumCategory.SEARCH -> {
                            val q = searchEditText.text.toString().trim()
                            if (q.length >= 2) RuVkTubeApp.instance.tmdbRepository.search(q, page = nextPage)
                            else emptyList()
                        }
                        NumCategory.TRENDING -> RuVkTubeApp.instance.tmdbRepository.getTrending(page = nextPage)
                        NumCategory.NEW_RELEASES -> RuVkTubeApp.instance.tmdbRepository.getNewDigitalReleases(page = nextPage)
                        NumCategory.ON_THE_AIR -> RuVkTubeApp.instance.tmdbRepository.getOnTheAirTv(page = nextPage)
                        NumCategory.MOVIES -> RuVkTubeApp.instance.tmdbRepository.getPopularMovies(page = nextPage)
                        NumCategory.SERIES -> RuVkTubeApp.instance.tmdbRepository.getPopularTv(page = nextPage)
                        else -> emptyList()
                    }
                }

                if (newItems.isNotEmpty()) {
                    currentPage = nextPage
                    posterAdapter.appendList(newItems)
                } else {
                    canLoadMore = false
                }
            } catch (e: Exception) {
                canLoadMore = false
            } finally {
                isLoadingNextPage = false
            }
        }
    }

    private fun performSearch(query: String) {
        currentFeedJob?.cancel()
        currentPage = 1
        canLoadMore = true
        isLoadingNextPage = false

        currentFeedJob = lifecycleScope.launch {
            loadingProgress.visibility = View.VISIBLE
            emptyText.visibility = View.GONE

            try {
                val results = withContext(Dispatchers.IO) {
                    RuVkTubeApp.instance.tmdbRepository.search(query, page = 1)
                }
                loadingProgress.visibility = View.GONE
                if (results.isNotEmpty()) {
                    emptyText.visibility = View.GONE
                    posterAdapter.submitList(results)
                    posterGridView.scrollToPosition(0)
                    updateHeroSpotlight(results.first())
                } else {
                    posterAdapter.submitList(emptyList())
                    clearHeroSpotlight()
                    emptyText.text = "Ничего не найдено по запросу \"$query\""
                    emptyText.visibility = View.VISIBLE
                }
            } catch (e: Exception) {
                loadingProgress.visibility = View.GONE
                emptyText.text = "Ошибка поиска: проверьте подключение к сети"
                emptyText.visibility = View.VISIBLE
            }
        }
    }

    private suspend fun loadFavorites(): List<MediaItem> = withContext(Dispatchers.IO) {
        val favs = RuVkTubeApp.instance.database.favoritesDao().getAllFavorites().firstOrNull() ?: emptyList()
        favs.map { f ->
            MediaItem(
                id = f.tmdbId,
                title = f.title,
                originalTitle = "",
                overview = f.overview ?: "",
                posterUrl = f.posterUrl,
                backdropUrl = f.backdropUrl,
                releaseDate = if (f.year > 0) "${f.year}-01-01" else "",
                year = f.year,
                voteAverage = f.rating,
                runtimeMinutes = f.runtimeMinutes,
                ageRating = f.ageRating,
                mediaType = if (f.mediaType == "TV") MediaType.TV else MediaType.MOVIE,
                country = f.country
            )
        }
    }

    private suspend fun loadHistory(): List<MediaItem> = withContext(Dispatchers.IO) {
        val hist = RuVkTubeApp.instance.database.historyDao().getAllHistory().firstOrNull() ?: emptyList()
        val items = mutableListOf<MediaItem>()
        for (h in hist) {
            var itemPoster = h.posterUrl
            var itemBackdrop = h.backdropUrl
            var itemYear = h.year
            var itemRating = h.rating
            var itemOverview = h.overview ?: ""
            var originalTitle = ""
            var runtime = h.runtimeMinutes
            var ageRating: String? = h.ageRating
            var countryStr = h.country

            val isTv = h.mediaType.equals("tv", ignoreCase = true)
            var posMs = h.positionMs
            var durMs = h.durationMs
            var lastStream = h.lastStreamUrl
            var sNum = h.season
            var eNum = h.episode

            if (isTv) {
                // Всегда берем самую свежую просмотренную серию из таблицы episode_progress
                val latestEp = RuVkTubeApp.instance.database.episodeProgressDao().getAllForShow(h.tmdbId).firstOrNull()
                if (latestEp != null && latestEp.positionMs > 5_000L) {
                    posMs = latestEp.positionMs
                    durMs = latestEp.durationMs
                    lastStream = latestEp.lastStreamUrl
                    sNum = latestEp.season
                    eNum = latestEp.episode
                }
            }

            if (runtime == 0 && durMs > 0L) {
                runtime = (durMs / 60_000L).toInt()
            }

            // Если постер или метаданные отсутствуют (старые записи), догружаем из TMDB и сохраняем в БД
            if ((itemPoster.isNullOrBlank() || ageRating.isNullOrBlank() || runtime == 0) && h.tmdbId > 0) {
                try {
                    val fullItem = if (isTv) {
                        RuVkTubeApp.instance.tmdbRepository.getTvDetails(h.tmdbId)
                    } else {
                        RuVkTubeApp.instance.tmdbRepository.getMovieDetails(h.tmdbId)
                    }
                    itemPoster = fullItem.posterUrl
                    itemBackdrop = fullItem.backdropUrl
                    itemYear = fullItem.year
                    itemRating = fullItem.voteAverage
                    itemOverview = fullItem.overview
                    originalTitle = fullItem.originalTitle
                    if (fullItem.runtimeMinutes > 0) runtime = fullItem.runtimeMinutes
                    ageRating = fullItem.ageRating
                    countryStr = fullItem.country

                    // Сохраняем обновленные данные в локальную БД
                    RuVkTubeApp.instance.database.historyDao().insertOrUpdate(
                        h.copy(
                            posterUrl = itemPoster,
                            backdropUrl = itemBackdrop,
                            year = itemYear,
                            rating = itemRating,
                            overview = itemOverview,
                            country = countryStr,
                            ageRating = ageRating,
                            runtimeMinutes = runtime
                        )
                    )
                } catch (e: Exception) {
                    // Игнорируем сетевые ошибки фонового обогащения
                }
            }

            items.add(
                MediaItem(
                    id = h.tmdbId,
                    title = h.title,
                    originalTitle = originalTitle,
                    overview = itemOverview,
                    posterUrl = itemPoster,
                    backdropUrl = itemBackdrop,
                    releaseDate = if (itemYear > 0) "$itemYear" else "",
                    year = itemYear,
                    voteAverage = itemRating,
                    runtimeMinutes = runtime,
                    ageRating = ageRating,
                    mediaType = if (isTv) MediaType.TV else MediaType.MOVIE,
                    watchPositionMs = posMs,
                    watchDurationMs = durMs,
                    lastStreamUrl = lastStream,
                    lastSeason = sNum,
                    lastEpisode = eNum,
                    country = countryStr
                )
            )
        }
        items
    }

    private fun updateHeroSpotlight(item: MediaItem) {
        currentMediaItem = item

        // Загрузка сочного полноэкранного Backdrop с кроссфейдом
        val backdropUrl = item.backdropUrl ?: item.posterUrl
        heroBackdrop.load(backdropUrl) {
            crossfade(300)
            placeholder(R.color.background_dark)
            error(R.color.background_dark)
        }

        heroTitle.text = item.title

        // Бейдж прогресса просмотра
        if (item.watchPositionMs > 5_000L) {
            badgeWatchProgress.visibility = View.VISIBLE
            if (item.mediaType == MediaType.TV && item.lastSeason > 0 && item.lastEpisode > 0) {
                badgeWatchProgress.text = "▶ S${item.lastSeason}E${item.lastEpisode} (${formatTime(item.watchPositionMs)})"
            } else {
                badgeWatchProgress.text = "▶ ${formatTime(item.watchPositionMs)}"
            }
        } else {
            badgeWatchProgress.visibility = View.GONE
        }

        // Бейдж возраста (18+, 16+, 12+, 6+, 0+)
        if (!item.ageRating.isNullOrBlank()) {
            badgeAge.visibility = View.VISIBLE
            badgeAge.text = item.ageRating
        } else {
            badgeAge.visibility = View.GONE
        }

        // Оценка
        if (item.voteAverage > 0) {
            badgeRating.visibility = View.VISIBLE
            badgeRating.text = "★ ${String.format("%.1f", item.voteAverage)}"
        } else {
            badgeRating.visibility = View.GONE
        }

        // Год
        if (item.year > 0) {
            badgeYear.visibility = View.VISIBLE
            badgeYear.text = item.year.toString()
        } else {
            badgeYear.visibility = View.GONE
        }

        // Страна
        if (!item.country.isNullOrBlank()) {
            badgeCountry.visibility = View.VISIBLE
            badgeCountry.text = item.country
        } else {
            badgeCountry.visibility = View.GONE
        }

        // Хронометраж
        if (item.runtimeMinutes > 0) {
            badgeRuntime.visibility = View.VISIBLE
            badgeRuntime.text = "${item.runtimeMinutes} мин"
        } else {
            badgeRuntime.visibility = View.GONE
        }

        // Оригинальное название
        if (item.originalTitle.isNotBlank() && item.originalTitle != item.title) {
            badgeOriginalTitle.visibility = View.VISIBLE
            badgeOriginalTitle.text = item.originalTitle
        } else {
            badgeOriginalTitle.visibility = View.GONE
        }

        // Описание сюжета
        heroOverview.text = if (item.overview.isNotBlank()) item.overview else "Описание отсутствует"

        // Фоновая дозагрузка возрастного рейтинга, страны и хронометража, если их еще нет в объекте
        if (item.ageRating.isNullOrBlank() || item.runtimeMinutes == 0 || item.country.isNullOrBlank()) {
            fetchExtraDetails(item)
        }
    }

    private fun fetchExtraDetails(item: MediaItem) {
        detailsFetchJob?.cancel()
        detailsFetchJob = lifecycleScope.launch {
            try {
                val detailed = if (item.mediaType == MediaType.MOVIE) {
                    RuVkTubeApp.instance.tmdbRepository.getMovieDetails(item.id)
                } else {
                    RuVkTubeApp.instance.tmdbRepository.getTvDetails(item.id)
                }

                if (currentMediaItem?.id == item.id) {
                    if (!detailed.ageRating.isNullOrBlank()) {
                        badgeAge.visibility = View.VISIBLE
                        badgeAge.text = detailed.ageRating
                    }
                    if (detailed.runtimeMinutes > 0) {
                        badgeRuntime.visibility = View.VISIBLE
                        badgeRuntime.text = "${detailed.runtimeMinutes} мин"
                    }
                    if (!detailed.country.isNullOrBlank()) {
                        badgeCountry.visibility = View.VISIBLE
                        badgeCountry.text = detailed.country
                    }
                }
            } catch (e: Exception) {
                // Игнорируем ошибки фоновой подгрузки
            }
        }
    }

    private fun openMovieDetails(item: MediaItem) {
        lastOpenedTmdbId = item.id
        lastOpenedPosition = posterGridView.selectedPosition
        val intent = Intent(this, DetailsActivity::class.java).apply {
            putExtra(DetailsActivity.EXTRA_MEDIA_ITEM, item)
        }
        startActivity(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::sideMenuAdapter.isInitialized) {
            when (sideMenuAdapter.selectedCategory) {
                NumCategory.HISTORY -> {
                    if (lastOpenedPosition < 0 && ::posterGridView.isInitialized && posterGridView.selectedPosition >= 0) {
                        lastOpenedPosition = posterGridView.selectedPosition
                    }
                    loadCategory(NumCategory.HISTORY, preservePosition = true)
                }
                NumCategory.FAVORITES -> {
                    if (lastOpenedPosition < 0 && ::posterGridView.isInitialized && posterGridView.selectedPosition >= 0) {
                        lastOpenedPosition = posterGridView.selectedPosition
                    }
                    loadCategory(NumCategory.FAVORITES, preservePosition = true)
                }
                NumCategory.SETTINGS -> updateSettingsUi()
                else -> {}
            }
        }
    }

    private fun setupSettingsListeners() {
        cardSettingApiKey.setOnClickListener {
            showApiKeyDialog()
        }

        cardSettingClearHistory.setOnClickListener {
            showClearHistoryDialog()
        }

        cardSettingClearFavorites.setOnClickListener {
            showClearFavoritesDialog()
        }

        cardSettingAudioCompression.setOnClickListener {
            AppPreferences.audioCompressionEnabled = !AppPreferences.audioCompressionEnabled
            updateAudioCompressionStatus()
        }

        cardSettingTvChannels.setOnClickListener {
            lifecycleScope.launch(Dispatchers.IO) {
                TvChannelsManager.syncAllChannels(this@MainActivity)
                withContext(Dispatchers.Main) {
                    TvChannelsManager.requestChannelsBrowsable(this@MainActivity)
                    Toast.makeText(this@MainActivity, "Каналы Android TV синхронизированы", Toast.LENGTH_SHORT).show()
                }
            }
        }

        cardSettingUpdate.setOnClickListener {
            checkUpdateManual()
        }
    }

    private fun updateSettingsUi() {
        val customKey = AppPreferences.tmdbApiKey
        if (customKey.isNotBlank()) {
            txtApiKeyStatus.text = "Ключ: ${customKey.take(6)}...${customKey.takeLast(4)}"
        } else {
            txtApiKeyStatus.text = "Используется встроенный ключ"
        }

        updateAudioCompressionStatus()

        val version = BuildConfig.VERSION_NAME
        txtVersionInfo.text = "Текущая версия: v$version • Нажмите для проверки"
    }

    private fun updateAudioCompressionStatus() {
        if (AppPreferences.audioCompressionEnabled) {
            txtAudioCompressionStatus.text = "Включено (компрессия диапазона и мягкое усиление +3 dB)"
        } else {
            txtAudioCompressionStatus.text = "Выключено (оригинальный стереозвук без обработки)"
        }
    }

    private fun showApiKeyDialog() {
        val input = EditText(this).apply {
            hint = "Введите ваш TMDB API v3 Key"
            setText(AppPreferences.tmdbApiKey)
            setSelection(text.length)
            setSingleLine()
            setPadding(24.dpToPx(), 16.dpToPx(), 24.dpToPx(), 16.dpToPx())
        }

        AlertDialog.Builder(this)
            .setTitle("TMDB API Ключ")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                val newKey = input.text.toString().trim()
                AppPreferences.tmdbApiKey = newKey
                updateSettingsUi()
                Toast.makeText(this, "Ключ TMDB обновлен", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .setNeutralButton("Сбросить") { _, _ ->
                AppPreferences.tmdbApiKey = ""
                updateSettingsUi()
                Toast.makeText(this, "Используется встроенный ключ", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showClearHistoryDialog() {
        AlertDialog.Builder(this)
            .setTitle("Очистка истории")
            .setMessage("Вы уверены, что хотите удалить все сохраненные позиции и историю просмотров?")
            .setPositiveButton("Очистить") { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) {
                    RuVkTubeApp.instance.database.historyDao().clearAll()
                    RuVkTubeApp.instance.database.episodeProgressDao().clearAll()
                    TvChannelsManager.syncHistoryChannel(this@MainActivity)
                    TvChannelsManager.clearWatchNext(this@MainActivity)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, "История просмотров очищена", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showClearFavoritesDialog() {
        AlertDialog.Builder(this)
            .setTitle("Очистка Избранного")
            .setMessage("Вы уверены, что хотите удалить все фильмы и сериалы из списка избранного?")
            .setPositiveButton("Очистить") { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) {
                    RuVkTubeApp.instance.database.favoritesDao().clearAll()
                    TvChannelsManager.syncFavoritesChannel(this@MainActivity)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, "Избранное очищено", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun checkUpdateManual() {
        txtVersionInfo.text = "Проверка обновлений..."
        lifecycleScope.launch {
            val update = UpdateManager.checkUpdate(force = true)
            if (update != null) {
                txtVersionInfo.text = "Доступно обновление: v${update.versionName}"
                showUpdateDialog(update)
            } else {
                txtVersionInfo.text = "У вас установлена последняя версия (v${BuildConfig.VERSION_NAME})"
                Toast.makeText(this@MainActivity, "Обновлений не найдено", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startUpdateDownload(update: UpdateInfo) {
        progressUpdateDownload.visibility = View.VISIBLE
        progressUpdateDownload.progress = 0
        txtVersionInfo.text = "Загрузка обновления v${update.versionName}..."
        Toast.makeText(this, "Началась загрузка обновления v${update.versionName}", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val file = UpdateManager.downloadApk(this@MainActivity, update.apkUrl) { percent ->
                progressUpdateDownload.progress = percent
                txtVersionInfo.text = "Загрузка обновления: $percent%"
            }
            progressUpdateDownload.visibility = View.GONE
            if (file != null && file.exists()) {
                txtVersionInfo.text = "Запуск установки..."
                UpdateManager.installApk(this@MainActivity, file)
            } else {
                txtVersionInfo.text = "Ошибка скачивания обновления"
                Toast.makeText(this@MainActivity, "Не удалось скачать обновление", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun checkBackgroundUpdate() {
        lifecycleScope.launch {
            // Фоновая проверка обновлений не чаще 1 раза в сутки (в Настройках — принудительно)
            val update = UpdateManager.checkUpdate(force = false)
            if (update != null && !isFinishing && !isDestroyed) {
                showUpdateDialog(update)
            }
        }
    }

    private fun showUpdateDialog(update: UpdateInfo) {
        if (isFinishing || isDestroyed) return
        try {
            val changelog = update.changelog ?: "Улучшения стабильности и новые возможности."
            AlertDialog.Builder(this)
                .setTitle("Доступна новая версия v${update.versionName}")
                .setMessage("Что нового:\n$changelog\n\nОбновить сейчас?")
                .setPositiveButton("Обновить") { _, _ ->
                    startUpdateDownload(update)
                }
                .setNegativeButton("Позже", null)
                .show()
        } catch (e: Exception) {
            // Защита от WindowManager$BadTokenException при сворачивании активности
        }
    }

    private fun onVoiceButtonClick() {
        if (isVoiceListening) {
            stopVoiceListening()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startVoiceListening()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), VOICE_PERMISSION_REQUEST)
        }
    }

    private fun startVoiceListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "Голосовой ввод недоступен на устройстве", Toast.LENGTH_SHORT).show()
            return
        }
        val recognizer = speechRecognizer ?: runCatching {
            SpeechRecognizer.createSpeechRecognizer(this).also {
                it.setRecognitionListener(voiceListener)
                speechRecognizer = it
            }
        }.getOrNull()
        if (recognizer == null) {
            Toast.makeText(this, "Не удалось запустить распознавание", Toast.LENGTH_SHORT).show()
            return
        }
        val voiceIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        runCatching { recognizer.startListening(voiceIntent) }
            .onSuccess { setVoiceListeningUi(true) }
            .onFailure {
                setVoiceListeningUi(false)
                Toast.makeText(this, "Не удалось запустить распознавание", Toast.LENGTH_SHORT).show()
            }
    }

    private fun stopVoiceListening() {
        if (isVoiceListening) {
            runCatching { speechRecognizer?.cancel() }
        }
        setVoiceListeningUi(false)
    }

    private fun setVoiceListeningUi(listening: Boolean) {
        isVoiceListening = listening
        if (!::searchEditText.isInitialized || !::searchMicBtn.isInitialized) return
        searchEditText.hint = if (listening) "Слушаю…" else "Поиск фильмов и сериалов..."
        searchMicBtn.setColorFilter(
            ContextCompat.getColor(this, if (listening) R.color.brand_primary else R.color.text_primary)
        )
        searchMicBtn.contentDescription = if (listening) "Остановить голосовой ввод" else "Голосовой поиск"
    }

    private fun applyVoiceQuery(phrase: String, submit: Boolean) {
        searchEditText.setText(phrase)
        searchEditText.setSelection(phrase.length)
        if (submit && phrase.isNotBlank() && sideMenuAdapter.selectedCategory == NumCategory.SEARCH) {
            searchJob?.cancel()
            performSearch(phrase.trim())
        }
    }

    private val voiceListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            val phrase = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.trim().orEmpty()
            if (phrase.isNotEmpty()) applyVoiceQuery(phrase, submit = false)
        }

        override fun onResults(results: Bundle?) {
            val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.trim().orEmpty()
            setVoiceListeningUi(false)
            if (phrase.isNotEmpty()) {
                applyVoiceQuery(phrase, submit = true)
            } else {
                Toast.makeText(this@MainActivity, "Ничего не расслышал — попробуй ещё", Toast.LENGTH_SHORT).show()
            }
        }

        override fun onError(error: Int) {
            setVoiceListeningUi(false)
            val message = when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Нужно разрешение на микрофон"
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Ничего не расслышал — попробуй ещё"
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Нет сети для распознавания"
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Распознаватель занят"
                else -> "Ошибка распознавания ($error)"
            }
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == VOICE_PERMISSION_REQUEST) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startVoiceListening()
            } else {
                Toast.makeText(this, "Нужно разрешение на микрофон", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onStop() {
        stopVoiceListening()
        super.onStop()
    }

    override fun onDestroy() {
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
        super.onDestroy()
    }

    private fun clearHeroSpotlight() {
        detailsFetchJob?.cancel()
        currentMediaItem = null
        heroBackdrop.setImageDrawable(null)
        heroTitle.text = ""
        badgeWatchProgress.visibility = View.GONE
        badgeAge.visibility = View.GONE
        badgeRating.visibility = View.GONE
        badgeYear.visibility = View.GONE
        badgeCountry.visibility = View.GONE
        badgeRuntime.visibility = View.GONE
        badgeOriginalTitle.visibility = View.GONE
        heroOverview.text = ""
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = ms / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // 1. Если фокус уже в боковом меню -> выход из приложения
                if (isViewDescendant(currentFocus, sideMenuContainer)) {
                    finish()
                    return
                }

                // 2. Если фокус в строке поиска или контейнере поиска -> фокус в боковое меню
                val searchContainer = findViewById<View>(R.id.search_container)
                if (currentFocus == searchEditText || (searchContainer != null && isViewDescendant(currentFocus, searchContainer))) {
                    focusSideMenu()
                    return
                }

                // 3. Если фокус в контейнере настроек -> переход в боковое меню
                if (settingsContainer.visibility == View.VISIBLE && isViewDescendant(currentFocus, settingsContainer)) {
                    focusSideMenu()
                    return
                }

                // 4. Если фокус в ленте постеров и позиция > 0 -> плавная перемотка ленты на 1-ю карточку (позиция 0)
                if (posterGridView.selectedPosition > 0) {
                    posterGridView.setSelectedPositionSmooth(0)
                    return
                }

                // 5. Если уже на 1-й карточке ленты (или в любом другом месте экрана) -> переход в боковое меню
                focusSideMenu()
            }
        })
    }

    private fun Int.dpToPx(): Int = (this * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_TARGET_CATEGORY = "extra_target_category"
        private const val VOICE_PERMISSION_REQUEST = 1001
    }
}
