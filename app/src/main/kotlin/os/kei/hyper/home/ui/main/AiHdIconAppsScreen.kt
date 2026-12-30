package os.kei.hyper.home.ui.main

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AiHdIconExcludeReason
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4DialogAction
import os.kei.hyper.home.ui.components.Os4DialogActions
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4LazyColumn
import os.kei.hyper.home.ui.components.Os4RefreshIconButton
import os.kei.hyper.home.ui.components.Os4ViewTabs
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Rocket
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

@Composable
internal fun AiHdIconAppsScreen(
  model: HomeViewModel,
  onBack: () -> Unit,
) {
  val ui by model.aiHdIcon.state.collectAsStateWithLifecycle()
  val context = LocalContext.current

  LaunchedEffect(model) {
    if (!ui.appsScanned || ui.snapshot == null) {
      model.aiHdIcon.refresh(includeApps = true, syncMirror = true)
    }
  }

  var selectedTab by rememberSaveable { mutableIntStateOf(0) }
  var query by rememberSaveable { mutableStateOf("") }
  var selectedPkg by rememberSaveable { mutableStateOf<String?>(null) }
  var showSheet by remember { mutableStateOf(false) }

  val filtered = remember(ui.apps, selectedTab, query) {
    val tabFiltered = when (selectedTab) {
      1 -> ui.apps.filter { it.status == AiHdIconAppStatus.GENERATED }
      2 -> ui.apps.filter { it.status == AiHdIconAppStatus.ELIGIBLE }
      else -> ui.apps
    }
    val trimmed = query.trim()
    if (trimmed.isEmpty()) tabFiltered
    else tabFiltered.filter {
      it.label.contains(trimmed, ignoreCase = true) || it.packageName.contains(trimmed, ignoreCase = true)
    }
  }

  val activeDetail = remember(ui.apps, selectedPkg) {
    selectedPkg?.let { pkg -> ui.apps.firstOrNull { it.packageName == pkg } }
  }

  val backdrop = rememberKeiHomeBlurBackdrop()
  val listState = rememberLazyListState()
  val behavior = MiuixScrollBehavior()
  var actionHeight by remember { mutableIntStateOf(0) }
  val showBackfillFab = ui.snapshot?.isGenerationReady == true && ui.eligibleCount > 0
  val actionBottomPadding = if (showBackfillFab) {
    maxOf(100.dp, with(LocalDensity.current) { actionHeight.toDp() } + 24.dp)
  } else {
    24.dp
  }

  Scaffold(
    backdrop = backdrop,
    modifier = Modifier.testTag("ai-hd-icons.apps.page"),
    topBar = {
      BlurredBar(backdrop, backdrop != null) {
        TopAppBar(
          title = stringResource(R.string.ai_hd_icon_apps_title),
          scrollBehavior = behavior,
          expandable = true,
          color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
          navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.testTag("ai-hd-icons.apps.back")) {
              Icon(
                rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp),
                stringResource(R.string.pack_back),
              )
            }
          },
          actions = {
            Os4RefreshIconButton(
              busy = ui.loading || ui.operating,
              onClick = { model.aiHdIcon.refresh(includeApps = true, syncMirror = true, clearMessages = true) },
              contentDescription = stringResource(R.string.refresh),
              modifier = Modifier.testTag("ai-hd-icons.apps.refresh"),
            )
          },
          bottomContent = {
            Os4ViewTabs(
              items = listOf(
                stringResource(R.string.ai_hd_icon_tab_all),
                stringResource(R.string.ai_hd_icon_tab_generated),
                stringResource(R.string.ai_hd_icon_tab_eligible),
              ),
              selectedIndex = selectedTab,
              onSelect = { selectedTab = it },
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
          },
        )
      }
    },
    floatingActionButton = {
      if (showBackfillFab) {
        PageActionFab(
          label = stringResource(R.string.ai_hd_icon_backfill_action, ui.eligibleCount),
          icon = MiuixIcons.Symbol.Rocket.toCachedImageVector(),
          onClick = { model.aiHdIcon.generateAllEligible() },
          enabled = !ui.operating && !ui.loading,
          busy = ui.operating,
          modifier = Modifier.testTag("ai-hd-icons.apps.fab.backfill"),
          onHeightChanged = { actionHeight = it },
        )
      }
    },
  ) { insets ->
    val contentPadding = PaddingValues(
      start = 16.dp,
      end = 16.dp,
      top = insets.calculateTopPadding() + 8.dp,
      bottom = insets.calculateBottomPadding() + actionBottomPadding,
    )
    Os4LazyColumn(
      state = listState,
      modifier = Modifier
        .fillMaxSize()
        .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
      listModifier = Modifier
        .testTag("ai-hd-icons.apps.list")
        .keiHomeTopBarScroll(behavior),
      contentPadding = contentPadding,
      verticalArrangement = Arrangement.spacedBy(8.dp),
      topAppBarScrollBehavior = behavior,
    ) {
      item("search", contentType = "search") {
        Os4SearchField(
          query = query,
          onQueryChange = { query = it },
          label = stringResource(R.string.ai_hd_icon_search_placeholder),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("ai-hd-icons.apps.search"),
        )
      }

      if (ui.operating) {
        item("progress", contentType = "progress") {
          AiHdAppsBatchProgressCard(model.aiHdIcon.progress)
        }
      }

      if (!ui.error.isNullOrBlank() || !ui.notice.isNullOrBlank()) {
        item("feedback", contentType = "feedback") {
          val isError = !ui.error.isNullOrBlank()
          val message = ui.error ?: ui.notice.orEmpty()
          val accent = if (isError) Os4BadgePalette.Pink else Os4BadgePalette.Success
          AnimatedVisibility(visible = message.isNotBlank()) {
            Card(
              Modifier
                .fillMaxWidth()
                .testTag(if (isError) "ai-hd-icons.apps.error" else "ai-hd-icons.apps.notice"),
              insideMargin = PaddingValues(14.dp),
            ) {
              Text(
                text = message,
                style = MiuixTheme.textStyles.body2,
                color = os4ReadableAccent(accent, LocalKeiHomeDarkTheme.current),
              )
            }
          }
        }
      }

      if (filtered.isEmpty() && !ui.loading) {
        item("empty", contentType = "empty") {
          Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
            Text(
              text = stringResource(R.string.ai_hd_icon_apps_empty),
              style = MiuixTheme.textStyles.body2,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
          }
        }
      } else {
        items(
          count = filtered.size,
          key = { index -> filtered[index].packageName },
          contentType = { "app" },
        ) { index ->
          val item = filtered[index]
          AiHdAppRowCard(
            item = item,
            mirrorRevision = ui.mirrorRevision,
            context = context,
            onClick = {
              selectedPkg = item.packageName
              showSheet = true
            },
          )
        }
      }
    }

    Os4DetailsSheet(
      show = showSheet && activeDetail != null,
      onDismissRequest = { showSheet = false },
      onDismissFinished = { if (!showSheet) selectedPkg = null },
      title = activeDetail?.label,
      summary = activeDetail?.packageName,
      modifier = Modifier.testTag("ai-hd-icons.apps.detail-sheet"),
    ) {
      val detail = activeDetail ?: return@Os4DetailsSheet
      AiHdAppDetailContent(
        item = detail,
        mirrorRevision = ui.mirrorRevision,
        generationReady = ui.snapshot?.isGenerationReady == true,
        operating = ui.operating,
        context = context,
        onGenerate = {
          model.aiHdIcon.generateApps(listOf(detail.packageName))
          showSheet = false
        },
        onDelete = {
          model.aiHdIcon.deleteApps(listOf(detail.packageName))
          showSheet = false
        },
      )
    }
  }
}

@Composable
private fun AiHdAppsBatchProgressCard(
  progressFlow: kotlinx.coroutines.flow.StateFlow<os.kei.hyper.home.status.AiHdIconBatchProgress?>,
) {
  val progress by progressFlow.collectAsStateWithLifecycle()
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      val active = progress
      if (active != null && active.total > 0) {
        LinearProgressIndicator(
          progress = (active.completed.toFloat() / active.total.toFloat()).coerceIn(0f, 1f),
          modifier = Modifier.fillMaxWidth(),
        )
        Text(
          text = if (!active.currentPackage.isNullOrBlank()) {
            stringResource(
              R.string.ai_hd_icon_backfill_running_pkg,
              active.completed,
              active.total,
              active.currentPackage,
            )
          } else {
            stringResource(R.string.ai_hd_icon_backfill_running, active.completed, active.total)
          },
          style = MiuixTheme.textStyles.footnote1,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
      } else {
        LinearProgressIndicator(Modifier.fillMaxWidth())
      }
    }
  }
}

@Composable
private fun AiHdAppRowCard(
  item: AiHdIconAppItem,
  mirrorRevision: Long,
  context: Context,
  onClick: () -> Unit,
) {
  val isMirror = item.status == AiHdIconAppStatus.GENERATED
  val cacheKey = "${item.packageName}|${if (isMirror) "m$mirrorRevision" else "o"}"
  val thumbnail by produceState<ImageBitmap?>(
    initialValue = AiHdThumbnailCache.get(cacheKey),
    key1 = cacheKey,
  ) {
    if (value != null) return@produceState
    value = AiHdThumbnailCache.load(cacheKey) {
      if (isMirror) {
        loadMirrorBitmap(context, item.packageName, targetPx = 132)
          ?: loadOriginalBitmap(context, item.packageName, targetPx = 132)
      } else {
        loadOriginalBitmap(context, item.packageName, targetPx = 132)
      }
    }
  }

  val statusLabel = when (item.status) {
    AiHdIconAppStatus.GENERATED -> stringResource(R.string.ai_hd_icon_status_generated)
    AiHdIconAppStatus.ELIGIBLE -> stringResource(R.string.ai_hd_icon_status_eligible)
    AiHdIconAppStatus.ALREADY_HD -> stringResource(R.string.ai_hd_icon_status_already_hd)
    AiHdIconAppStatus.EXCLUDED -> stringResource(R.string.ai_hd_icon_status_excluded)
  }
  val statusColor = when (item.status) {
    AiHdIconAppStatus.GENERATED -> Os4BadgePalette.Success
    AiHdIconAppStatus.ELIGIBLE -> Os4BadgePalette.Blue
    AiHdIconAppStatus.ALREADY_HD -> MiuixTheme.colorScheme.onSurfaceSecondary
    AiHdIconAppStatus.EXCLUDED -> Os4BadgePalette.Warning
  }
  val specSummary = buildString {
    if (item.isAdaptiveOrVector) {
      append(stringResource(R.string.ai_hd_icon_detail_type_adaptive))
    } else if (item.originalWidthPx > 0 && item.originalHeightPx > 0) {
      append("${item.originalWidthPx}×${item.originalHeightPx}")
    } else {
      append(item.packageName)
    }
    val gen = item.generatedEntry
    if (gen != null && gen.widthPx > 0 && gen.heightPx > 0) {
      append(" → ${gen.widthPx}×${gen.heightPx}")
    }
  }

  Card(
    modifier = Modifier.fillMaxWidth(),
    cornerRadius = 16.dp,
    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    pressFeedbackType = PressFeedbackType.Sink,
    showIndication = true,
    onClick = onClick,
  ) {
    Row(
      Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        Modifier
          .size(44.dp)
          .clip(RoundedCornerShape(11.dp))
          .background(MiuixTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
      ) {
        thumbnail?.let { bmp ->
          Image(
            bitmap = bmp,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
          )
        }
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = item.label,
          style = MiuixTheme.textStyles.body1,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = specSummary,
          style = MiuixTheme.textStyles.footnote1,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      MetadataPill(label = statusLabel, color = statusColor, compact = true)
    }
  }
}

@Composable
private fun AiHdAppDetailContent(
  item: AiHdIconAppItem,
  mirrorRevision: Long,
  generationReady: Boolean,
  operating: Boolean,
  context: Context,
  onGenerate: () -> Unit,
  onDelete: () -> Unit,
) {
  val beforeBitmap by produceState<ImageBitmap?>(null, item.packageName) {
    value = withContext(Dispatchers.IO) { loadOriginalBitmap(context, item.packageName) }
  }
  val afterBitmap by produceState<ImageBitmap?>(null, item.packageName, mirrorRevision, item.status) {
    value = withContext(Dispatchers.IO) { loadMirrorBitmap(context, item.packageName) }
  }

  Column(
    Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Row(
      Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      ComparisonTile(
        label = stringResource(R.string.ai_hd_icon_detail_before),
        subtitle = if (item.isAdaptiveOrVector) {
          stringResource(R.string.ai_hd_icon_detail_type_adaptive)
        } else if (item.originalWidthPx > 0) {
          "${item.originalWidthPx}×${item.originalHeightPx}"
        } else {
          stringResource(R.string.ai_hd_icon_detail_type_unknown)
        },
        bitmap = beforeBitmap,
        modifier = Modifier.weight(1f),
      )
      ComparisonTile(
        label = stringResource(R.string.ai_hd_icon_detail_after),
        subtitle = item.generatedEntry?.let { entry ->
          if (entry.widthPx > 0) "${entry.widthPx}×${entry.heightPx}"
          else Formatter.formatShortFileSize(context, entry.sizeBytes)
        } ?: stringResource(R.string.ai_hd_icon_detail_not_generated),
        bitmap = afterBitmap,
        modifier = Modifier.weight(1f),
      )
    }

    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
      DetailKeyValueRow(
        label = stringResource(R.string.ai_hd_icon_detail_origin_type),
        value = when {
          item.isAdaptiveOrVector -> stringResource(R.string.ai_hd_icon_detail_type_adaptive)
          item.originalWidthPx > 0 -> stringResource(
            R.string.ai_hd_icon_detail_type_bitmap,
            item.originalWidthPx,
            item.originalHeightPx,
          )
          else -> stringResource(R.string.ai_hd_icon_detail_type_unknown)
        },
      )
      item.generatedEntry?.let { entry ->
        Os4InsetDivider(start = 16.dp)
        DetailKeyValueRow(
          label = stringResource(R.string.ai_hd_icon_detail_generated_size),
          value = Formatter.formatShortFileSize(context, entry.sizeBytes),
        )
      }
      val reason = when {
        item.excludeReason == AiHdIconExcludeReason.BLACKLIST ->
          stringResource(R.string.ai_hd_icon_detail_reason_blacklist)
        item.excludeReason == AiHdIconExcludeReason.CLOUD_BLACKLIST ->
          stringResource(R.string.ai_hd_icon_detail_reason_cloud_blacklist)
        item.excludeReason == AiHdIconExcludeReason.SECRET_BLACKLIST ->
          stringResource(R.string.ai_hd_icon_detail_reason_secret_blacklist)
        item.excludeReason == AiHdIconExcludeReason.DEVELOPER_OPT_OUT ->
          stringResource(R.string.ai_hd_icon_detail_reason_optout)
        item.excludeReason == AiHdIconExcludeReason.MULTIPLE_ALIASES ->
          stringResource(R.string.ai_hd_icon_detail_reason_alias)
        item.excludeReason == AiHdIconExcludeReason.OEM_SKIPPED ->
          stringResource(R.string.ai_hd_icon_detail_reason_oem_skipped)
        item.status == AiHdIconAppStatus.ALREADY_HD ->
          stringResource(R.string.ai_hd_icon_detail_reason_hd)
        item.status == AiHdIconAppStatus.GENERATED && !item.canRegenerate ->
          stringResource(R.string.ai_hd_icon_detail_reason_generated_no_regen)
        else -> null
      }
      if (reason != null) {
        Os4InsetDivider(start = 16.dp)
        Text(
          text = reason,
          style = MiuixTheme.textStyles.footnote1,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
      }
    }

    val canGenerate = generationReady && !operating &&
      (item.status == AiHdIconAppStatus.ELIGIBLE ||
        (item.status == AiHdIconAppStatus.GENERATED && item.canRegenerate))
    val actions = buildList {
      if (item.status == AiHdIconAppStatus.GENERATED) {
        add(
          Os4DialogAction(
            text = stringResource(R.string.ai_hd_icon_detail_delete),
            onClick = onDelete,
            enabled = !operating,
            role = GlassDialogButtonRole.Destructive,
          ),
        )
      }
      add(
        Os4DialogAction(
          text = stringResource(
            if (item.status == AiHdIconAppStatus.GENERATED) R.string.ai_hd_icon_detail_regenerate
            else R.string.ai_hd_icon_detail_generate,
          ),
          onClick = onGenerate,
          enabled = canGenerate,
          role = GlassDialogButtonRole.Primary,
        ),
      )
    }
    Os4DialogActions(actions = actions, preserveOrder = true)
  }
}

@Composable
private fun ComparisonTile(
  label: String,
  subtitle: String,
  bitmap: ImageBitmap?,
  modifier: Modifier = Modifier,
) {
  Card(modifier, insideMargin = PaddingValues(14.dp)) {
    Column(
      Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Box(
        Modifier
          .size(84.dp)
          .clip(RoundedCornerShape(20.dp))
          .background(MiuixTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
      ) {
        bitmap?.let {
          Image(
            bitmap = it,
            contentDescription = label,
            modifier = Modifier.fillMaxSize(),
          )
        }
      }
      Text(
        text = label,
        style = MiuixTheme.textStyles.body2,
        fontWeight = FontWeight.Medium,
      )
      Text(
        text = subtitle,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun DetailKeyValueRow(label: String, value: String) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 12.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style = MiuixTheme.textStyles.body2,
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
    )
    Text(
      text = value,
      style = MiuixTheme.textStyles.body2,
      fontWeight = FontWeight.Medium,
    )
  }
}

private object AiHdThumbnailCache {
  private val cache = object : android.util.LruCache<String, ImageBitmap>(4 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
      (value.width * value.height * 4).coerceAtLeast(1)
  }
  private val limiter = kotlinx.coroutines.sync.Semaphore(3)

  fun get(key: String): ImageBitmap? = cache.get(key)

  suspend fun load(key: String, decode: () -> ImageBitmap?): ImageBitmap? {
    cache.get(key)?.let { return it }
    return limiter.acquire().let {
      try {
        cache.get(key)?.let { return@let it }
        withContext(Dispatchers.IO) { decode() }?.also { cache.put(key, it) }
      } finally {
        limiter.release()
      }
    }
  }
}

private fun loadMirrorBitmap(context: Context, packageName: String, targetPx: Int = 0): ImageBitmap? {
  val file = os.kei.hyper.home.iconpack.AiHdIconLocalStore.systemIconFile(context, packageName) ?: return null
  val opts = BitmapFactory.Options().apply {
    inPreferredConfig = Bitmap.Config.ARGB_8888
    inScaled = false
    if (targetPx > 0) {
      inJustDecodeBounds = true
      BitmapFactory.decodeFile(file.absolutePath, this)
      val maxDim = maxOf(outWidth, outHeight)
      var sample = 1
      while (maxDim / (sample * 2) >= targetPx) sample *= 2
      inSampleSize = sample
      inJustDecodeBounds = false
    }
  }
  return runCatching { BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap() }.getOrNull()
}

private fun loadOriginalBitmap(context: Context, packageName: String, targetPx: Int = 192): ImageBitmap? = runCatching {
  val pm = context.packageManager
  val info = pm.getApplicationInfo(packageName, android.content.pm.PackageManager.ApplicationInfoFlags.of(0L))
  if (info.icon == 0) return null
  val drawable = pm.getResourcesForApplication(info).getDrawable(info.icon, null)?.mutate() ?: return null
  val size = targetPx.coerceIn(64, 192)
  val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bitmap)
  drawable.setBounds(0, 0, size, size)
  drawable.draw(canvas)
  bitmap.asImageBitmap()
}.getOrNull()
