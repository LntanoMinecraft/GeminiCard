package com.example.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesomeMosaic
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.outlined.AutoAwesomeMosaic
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.viewmodel.WorkbenchViewModel

enum class AppDestination(
  @StringRes val labelRes: Int,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val testTag: String,
) {
  WORKBENCH(
    labelRes = R.string.nav_workbench,
    selectedIcon = Icons.Filled.AutoAwesomeMosaic,
    unselectedIcon = Icons.Outlined.AutoAwesomeMosaic,
    testTag = "nav_tab_workbench",
  ),
  STYLE(
    labelRes = R.string.nav_style,
    selectedIcon = Icons.Filled.Palette,
    unselectedIcon = Icons.Outlined.Palette,
    testTag = "nav_tab_style",
  ),
  ABOUT(
    labelRes = R.string.nav_about,
    selectedIcon = Icons.Filled.Info,
    unselectedIcon = Icons.Outlined.Info,
    testTag = "nav_tab_about",
  ),
}

private val ExpressiveSpringSpec = spring<Float>(
  dampingRatio = 0.62f,
  stiffness = 380f,
)

@Composable
fun AppNavShell(
  viewModel: WorkbenchViewModel,
  onLanguageApplied: () -> Unit,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  var currentDestination by rememberSaveable { mutableStateOf(AppDestination.WORKBENCH) }
  var aboutOpenedAsSubpage by rememberSaveable { mutableStateOf(false) }

  val snackbarHostState = remember { SnackbarHostState() }
  LaunchedEffect(uiState.statusMessage) {
    val msg = uiState.statusMessage ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(msg)
    viewModel.clearMessage()
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useNavRail = maxWidth >= 600.dp

    if (aboutOpenedAsSubpage) {
      AboutScreen(
        showTopBackBar = true,
        hasBottomPillBar = false,
        onBack = { aboutOpenedAsSubpage = false },
        onLinkOpenFailed = { viewModel.showMessage(it) },
      )
    } else if (useNavRail) {
      Row(
        modifier = Modifier
          .fillMaxSize()
          .background(MaterialTheme.colorScheme.surface)
      ) {
        NavigationRail(
          containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
          modifier = Modifier.fillMaxHeight(),
        ) {
          Spacer(modifier = Modifier.height(16.dp))
          AppDestination.entries.forEach { dest ->
            val selected = dest == currentDestination
            NavigationRailItem(
              selected = selected,
              onClick = { currentDestination = dest },
              icon = {
                Icon(
                  imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                  contentDescription = stringResource(dest.labelRes),
                )
              },
              label = { Text(text = stringResource(dest.labelRes)) },
              modifier = Modifier.testTag(dest.testTag),
            )
          }
        }

        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
          DestinationContent(
            destination = currentDestination,
            viewModel = viewModel,
            hasBottomPillBar = false,
            onOpenAboutSubpage = { aboutOpenedAsSubpage = true },
            onLanguageApplied = onLanguageApplied,
          )
          SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .navigationBarsPadding()
              .padding(bottom = 16.dp),
          )
        }
      }
    } else {
      Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = {
          SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
              .navigationBarsPadding()
              .padding(bottom = 84.dp),
          )
        },
      ) { _ ->
        Box(modifier = Modifier.fillMaxSize()) {
          DestinationContent(
            destination = currentDestination,
            viewModel = viewModel,
            hasBottomPillBar = true,
            onOpenAboutSubpage = { aboutOpenedAsSubpage = true },
            onLanguageApplied = onLanguageApplied,
          )

          ExpandingFloatingPillNavBar(
            currentDestination = currentDestination,
            onSelect = { currentDestination = it },
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .navigationBarsPadding()
              .padding(bottom = 12.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun DestinationContent(
  destination: AppDestination,
  viewModel: WorkbenchViewModel,
  hasBottomPillBar: Boolean,
  onOpenAboutSubpage: () -> Unit,
  onLanguageApplied: () -> Unit,
) {
  when (destination) {
    AppDestination.WORKBENCH -> WorkbenchScreen(
      viewModel = viewModel,
      hasBottomPillBar = hasBottomPillBar,
    )
    AppDestination.STYLE -> StyleScreen(
      viewModel = viewModel,
      hasBottomPillBar = hasBottomPillBar,
      onOpenAboutSubpage = onOpenAboutSubpage,
      onLanguageApplied = onLanguageApplied,
    )
    AppDestination.ABOUT -> AboutScreen(
      showTopBackBar = false,
      hasBottomPillBar = hasBottomPillBar,
      onBack = {},
      onLinkOpenFailed = { viewModel.showMessage(it) },
    )
  }
}

/**
 * Signature Lntano M3 Expressive Expanding Floating Pill Navigation Bar.
 * Unselected destinations display icon-only; selecting expands a secondaryContainer pill
 * with icon + label using spring physics (dampingRatio = 0.62f, stiffness = 380f).
 */
@Composable
fun ExpandingFloatingPillNavBar(
  currentDestination: AppDestination,
  onSelect: (AppDestination) -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier
      .testTag("floating_pill_nav_bar")
      .animateContentSize(
        animationSpec = spring(
          dampingRatio = 0.62f,
          stiffness = 380f,
        )
      ),
    shape = CircleShape,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    tonalElevation = 4.dp,
    shadowElevation = 6.dp,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      AppDestination.entries.forEach { dest ->
        val selected = dest == currentDestination
        val pillColor by animateColorAsState(
          targetValue = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
          } else {
            Color.Transparent
          },
          label = "navPillColor",
        )
        val contentColor by animateColorAsState(
          targetValue = if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
          } else {
            MaterialTheme.colorScheme.onSurfaceVariant
          },
          label = "navContentColor",
        )
        val iconScale by animateFloatAsState(
          targetValue = if (selected) 1.06f else 1.0f,
          animationSpec = ExpressiveSpringSpec,
          label = "navIconScale",
        )

        Row(
          modifier = Modifier
            .testTag(dest.testTag)
            .clip(CircleShape)
            .background(pillColor)
            .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null,
              role = Role.Tab,
              onClick = { onSelect(dest) },
            )
            .padding(
              horizontal = if (selected) 18.dp else 14.dp,
              vertical = 12.dp,
            ),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
        ) {
          Icon(
            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
            contentDescription = stringResource(dest.labelRes),
            tint = contentColor,
            modifier = Modifier
              .size(22.dp)
              .scale(iconScale),
          )
          AnimatedVisibility(
            visible = selected,
            enter = expandHorizontally(
              animationSpec = spring(
                dampingRatio = 0.62f,
                stiffness = 380f,
              ),
              expandFrom = Alignment.Start,
            ) + fadeIn(
              animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
            ),
            exit = shrinkHorizontally(
              animationSpec = spring(
                dampingRatio = 0.72f,
                stiffness = 420f,
              ),
              shrinkTowards = Alignment.Start,
            ) + fadeOut(),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = stringResource(dest.labelRes),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = contentColor,
                maxLines = 1,
                softWrap = false,
              )
            }
          }
        }
      }
    }
  }
}
