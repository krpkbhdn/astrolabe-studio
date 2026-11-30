package com.github.krpkbhdn.astrolabe.ui.palette

import androidx.compose.ui.graphics.vector.ImageVector
import com.github.krpkbhdn.astrolabe.claude.launch.LaunchMode
import com.github.krpkbhdn.astrolabe.claude.session.AgentStatus
import com.github.krpkbhdn.astrolabe.project.Project
import com.github.krpkbhdn.astrolabe.ui.icons.Icons
import com.github.krpkbhdn.astrolabe.ui.projectsettings.ProjectSettingsSection
import com.github.krpkbhdn.astrolabe.ui.run.RunEntry
import com.github.krpkbhdn.astrolabe.ui.shortcuts.AppShortcut
import com.github.krpkbhdn.astrolabe.ui.sessions.SessionsTab
import com.github.krpkbhdn.astrolabe.ui.settings.SettingsCategory
import com.github.krpkbhdn.astrolabe.ui.state.AppState
import com.github.krpkbhdn.astrolabe.ui.state.GroupDialogRequest
import com.github.krpkbhdn.astrolabe.ui.state.ProjectTab
import com.github.krpkbhdn.astrolabe.ui.state.Route
import com.github.krpkbhdn.astrolabe.ui.state.ThemeMode
import com.github.krpkbhdn.astrolabe.ui.state.byUrgency
import com.github.krpkbhdn.astrolabe.ui.state.sessionTitle

enum class PaletteGroup(val title: String) { SESSIONS("Sessions"), PROJECTS("Projects"), ACTIONS("Actions") }

/** One row of the command palette: [avatarOf] draws a project avatar, [status] a traffic light, otherwise [icon]. */
data class PaletteItem(
    val id: String,
    val title: String,
    val group: PaletteGroup,
    val subtitle: String = "",
    val icon: ImageVector? = null,
    val avatarOf: String? = null,
    val status: AgentStatus? = null,
    val shortcut: AppShortcut? = null,
    val run: () -> Unit,
)

/** Everything the palette can jump to or do right now, derived from the live app state. */
fun paletteItems(state: AppState, systemDark: Boolean): List<PaletteItem> =
    sessionItems(state) + projectItems(state) + globalActions(state, systemDark) + projectActions(state) + gitActions(state)

private fun sessionItems(state: AppState): List<PaletteItem> =
    byUrgency(state.live.sessions).map { session ->
        PaletteItem(
            id = "session-${session.astrolabeSessionId}",
            title = sessionTitle(session),
            group = PaletteGroup.SESSIONS,
            subtitle = state.projects.nameOf(session.projectId),
            status = session.status,
            run = { state.openSession(session.astrolabeSessionId) },
        )
    }

private fun projectItems(state: AppState): List<PaletteItem> =
    (state.projects.projects.map { it to "project" } + state.projects.groups.map { it to "group" }).map { (project, kind) ->
        PaletteItem(
            id = "$kind-${project.id}",
            title = if (project.group) "Open group ${project.name}" else project.name,
            group = PaletteGroup.PROJECTS,
            subtitle = project.path.toString(),
            avatarOf = project.name,
            run = { state.navigate(Route.Project(project.id)) },
        )
    }

private fun globalActions(state: AppState, systemDark: Boolean): List<PaletteItem> = listOf(
    PaletteItem("add-project", "Add project", PaletteGroup.ACTIONS, "Pick a folder to manage", Icons.FolderPlus, shortcut = AppShortcut.ADD_PROJECT, run = state::requestAddProject),
    PaletteItem("new-group", "New group", PaletteGroup.ACTIONS, "Bundle projects into one workspace", Icons.FolderPlus) { state.projects.groupDialog = GroupDialogRequest(null) },
    PaletteItem("overview", "Go to overview", PaletteGroup.ACTIONS, icon = Icons.Grid, shortcut = AppShortcut.OVERVIEW) { state.navigate(Route.Overview) },
    PaletteItem("sessions", "Sessions", PaletteGroup.ACTIONS, "Every session of every project", Icons.Layers, shortcut = AppShortcut.ALL_SESSIONS) { state.openSessions(SessionsTab.ACTIVE) },
    PaletteItem("search-sessions", "Search sessions", PaletteGroup.ACTIONS, "Find text in past conversations", Icons.Search, shortcut = AppShortcut.SEARCH_SESSIONS) { state.openSessions(SessionsTab.HISTORY) },
    PaletteItem("usage-history", "Show usage history", PaletteGroup.ACTIONS, "Cost per day, project and model", Icons.Gauge) { state.navigate(Route.Usage) },
    PaletteItem("ask-assistant", "Ask assistant", PaletteGroup.ACTIONS, "Send a request to the Assistant", Icons.Sparkles, shortcut = AppShortcut.QUICK_REQUEST) { state.quickRequestOpen = true },
    PaletteItem("assistant", "Assistant", PaletteGroup.ACTIONS, "Ask Claude something unrelated to your projects", Icons.Sparkles, shortcut = AppShortcut.ASSISTANT) { state.navigate(Route.Assistant) },
    PaletteItem("assistant-help", "Assistant help", PaletteGroup.ACTIONS, "Hotkeys and what the Assistant can do", Icons.Book) { state.assistantHelpOpen = true },
    PaletteItem("assistant-startup", "Assistant at startup: ${state.settings.assistantStartup.label}", PaletteGroup.ACTIONS, "Choose to cycle: ask, start automatically, never", Icons.Sparkles) { state.prefs.cycleAssistantStartup() },
    PaletteItem("next-waiting", "Answer next waiting session", PaletteGroup.ACTIONS, "Jump to the session that needs you", Icons.Message, shortcut = AppShortcut.NEXT_WAITING) { state.answers.answerNextWaiting() },
    PaletteItem("teams", "Manage teams", PaletteGroup.ACTIONS, "Roles and models of your agent teams", Icons.Users) { state.navigate(Route.Teams) },
    PaletteItem("prompts", "Prompt Library", PaletteGroup.ACTIONS, "Reusable task texts", Icons.Message) { state.navigate(Route.Prompts) },
    PaletteItem("author-config", "Author configuration", PaletteGroup.ACTIONS, "Install or update the author's Claude setup", Icons.Sparkles) { state.author.openManage() },
    PaletteItem("code-mode-settings", "Show Code Mode settings", PaletteGroup.ACTIONS, "Choose where Code Mode scripts run", Icons.Settings) { state.settingsDialog.show(SettingsCategory.CODE_MODE) },
    PaletteItem("project-presets","Project presets", PaletteGroup.ACTIONS, "Build the setups you apply to projects", Icons.Tasks) { state.settingsDialog.show(SettingsCategory.PRESETS) },
    PaletteItem("show-tools", "Show tools", PaletteGroup.ACTIONS, "Language servers and the tools they need", Icons.Cpu) { state.settingsDialog.show(SettingsCategory.TOOLS) },
    PaletteItem("apply-preset", "Apply preset to project", PaletteGroup.ACTIONS, "Review and apply a project preset", Icons.Tasks) { state.applyPreset.open((state.route as? Route.Project)?.id) },
    PaletteItem("plugins", "Open plugins", PaletteGroup.ACTIONS, "Install and manage Claude plugins", Icons.Plug) { state.navigate(Route.Plugins) },
    PaletteItem("mcp", "Open MCP servers", PaletteGroup.ACTIONS, "Servers that give Claude extra tools", Icons.Server) { state.navigate(Route.Mcp) },
    PaletteItem("skills", "Open skills", PaletteGroup.ACTIONS, "Instructions Claude loads on demand", Icons.Book) { state.navigate(Route.Skills) },
    PaletteItem("notifications", "Show notifications", PaletteGroup.ACTIONS, icon = Icons.Bell, shortcut = AppShortcut.NOTIFICATIONS) { state.notificationsOpen = true },
    PaletteItem("usage", "Show usage", PaletteGroup.ACTIONS, "Limits, context and cost", Icons.Gauge, shortcut = AppShortcut.USAGE) { state.usageOpen = true },
    PaletteItem("toggle-sound", "Toggle notification sound", PaletteGroup.ACTIONS, if (state.settings.notificationSound) "Currently on" else "Currently off", Icons.Bell) { state.prefs.toggleNotificationSound() },
    PaletteItem("toggle-dnd", "Toggle do not disturb", PaletteGroup.ACTIONS, if (state.settings.doNotDisturb) "Currently on" else "Currently off", Icons.Bell) { state.prefs.toggleDoNotDisturb() },
    PaletteItem("toggle-theme", "Toggle light and dark theme", PaletteGroup.ACTIONS, icon = Icons.Sun, shortcut = AppShortcut.TOGGLE_THEME) { state.prefs.toggleTheme(systemDark) },
    PaletteItem("system-theme", "Use the system theme", PaletteGroup.ACTIONS, icon = Icons.Monitor) { state.prefs.setThemeMode(ThemeMode.SYSTEM) },
    PaletteItem("settings", "Settings", PaletteGroup.ACTIONS, "Theme, notifications, Assistant, updates and more", Icons.Settings, shortcut = AppShortcut.APP_SETTINGS) { state.settingsDialog.show() },
    PaletteItem("shortcuts", "Keyboard shortcuts", PaletteGroup.ACTIONS, icon = Icons.Command, shortcut = AppShortcut.SHORTCUT_SHEET) { state.shortcutsOpen = true },
    PaletteItem("toggle-sidebar", "Toggle sidebar", PaletteGroup.ACTIONS, icon = Icons.PanelLeftClose, shortcut = AppShortcut.TOGGLE_SIDEBAR, run = state.prefs::toggleSidebar),
)

private fun shellActions(state: AppState, projectId: Long, here: String): List<PaletteItem> {
    val default = state.shells.default ?: return emptyList()
    val openDefault = PaletteItem("open-terminal", "Open terminal", PaletteGroup.ACTIONS, "$here: ${default.name}", Icons.SquareTerminal, shortcut = AppShortcut.OPEN_TERMINAL) { state.shells.open(projectId, default) }
    val perShell = state.shells.available.map { shell ->
        PaletteItem("open-terminal-${shell.name}", "Open terminal: ${shell.name}", PaletteGroup.ACTIONS, here, Icons.SquareTerminal) { state.shells.open(projectId, shell) }
    }
    return listOf(openDefault) + perShell
}

private fun projectActions(state: AppState): List<PaletteItem> {
    val route = state.route as? Route.Project ?: return emptyList()
    val project = state.projects.all.firstOrNull { it.id == route.id } ?: return emptyList()
    val here = "in ${project.name}"
    return launchActions(state, project, here) + runReviewWebActions(state, project, here) +
        if (project.group) groupActions(state, project, here) else projectOnlyActions(state, project, here)
}

private fun runReviewWebActions(state: AppState, project: Project, here: String) = listOfNotNull(
    state.runs.selectedOf(project.id)?.let { runItem(state, it, here) },
    state.runs.selectedOf(project.id)?.takeIf { it.running }?.let { entry -> PaletteItem("stop-run", "Stop ${entry.name}", PaletteGroup.ACTIONS, here, Icons.Stop) { state.runs.stop(entry.id) } },
    PaletteItem("show-run", "Show run console", PaletteGroup.ACTIONS, here, Icons.SquareTerminal) { state.select(project.id, ProjectTab.Run) },
    PaletteItem("show-review", "Show review", PaletteGroup.ACTIONS, here, Icons.Eye, shortcut = AppShortcut.REVIEW_TAB) { state.select(project.id, ProjectTab.Review) },
    PaletteItem("show-web-review", "Show web review", PaletteGroup.ACTIONS, here, Icons.Globe, shortcut = AppShortcut.WEB_TAB) { state.select(project.id, ProjectTab.Web) },
)

private fun launchActions(state: AppState, project: Project, here: String) = listOf(
    PaletteItem("launch", "Launch Claude", PaletteGroup.ACTIONS, here, Icons.Play, shortcut = AppShortcut.NEW_SESSION) { state.sessions.launch(project.id, LaunchMode.NEW) },
    PaletteItem("start-task", if (project.group) "Start task on group" else "Start task with team", PaletteGroup.ACTIONS, here, Icons.Users) { state.tasks.open(project.id) },
    PaletteItem("continue", "Continue last session", PaletteGroup.ACTIONS, here, Icons.ArrowRight) { state.sessions.launch(project.id, LaunchMode.CONTINUE) },
    PaletteItem("resume", "Resume a session", PaletteGroup.ACTIONS, here, Icons.Rewind) { state.sessions.launch(project.id, LaunchMode.RESUME_PICKER) },
)

private fun contextActions(state: AppState, project: Project, here: String): List<PaletteItem> {
    val tab = state.viewOf(project.id).selected as? ProjectTab.Session ?: return emptyList()
    return listOf(
        PaletteItem("context-usage", "Show context usage", PaletteGroup.ACTIONS, "$here: how full the context window is", Icons.Gauge, shortcut = AppShortcut.CONTEXT_USAGE) { state.contextSessionId = tab.astrolabeSessionId },
        PaletteItem("compact-context", "Compact context", PaletteGroup.ACTIONS, "$here: types /compact into the session", Icons.Zap) { state.requestCompactContext(tab.astrolabeSessionId) },
    )
}

private fun projectOnlyActions(state: AppState, project: Project, here: String): List<PaletteItem> {
    return shellActions(state, project.id, here) + listOfNotNull(
        PaletteItem("open-folder", "Open folder", PaletteGroup.ACTIONS, here, Icons.FolderOpen) { state.environment.openFolder(project) },
        PaletteItem("open-ide", "Open in IDE", PaletteGroup.ACTIONS, here, Icons.Code) { state.environment.openIde(project) },
        PaletteItem("add-ide", "Add IDE...", PaletteGroup.ACTIONS, here, Icons.Code) { state.environment.ideDialogOpen = true },
        PaletteItem("project-settings", "Project settings", PaletteGroup.ACTIONS, "$here: model, languages, plugins, MCP servers, skills", Icons.Settings, shortcut = AppShortcut.PROJECT_SETTINGS) { state.extensions.openProjectSettings(project) },
        PaletteItem("set-up-languages", "Set up languages", PaletteGroup.ACTIONS, here, Icons.Code) { state.extensions.openProjectSettings(project, ProjectSettingsSection.LANGUAGES) },
        PaletteItem("show-activity", "Show activity", PaletteGroup.ACTIONS, here, Icons.Activity, shortcut = AppShortcut.ACTIVITY_TAB) { state.select(project.id, ProjectTab.Activity) },
        PaletteItem("toggle-agents", "Toggle agents panel", PaletteGroup.ACTIONS, here, Icons.PanelRightClose, shortcut = AppShortcut.TOGGLE_AGENTS, run = state.prefs::toggleAgents),
        *contextActions(state, project, here).toTypedArray(),
        state.viewOf(project.id).focusedSession?.let { state.live.find(it) }?.let { session ->
            PaletteItem("switch-model", "Switch model", PaletteGroup.ACTIONS, "$here, opens Claude's picker (Alt+P)", Icons.Cpu) { state.sessions.openClaudeModelPicker(session) }
        },
    )
}

private fun groupActions(state: AppState, group: Project, here: String) = listOf(
    PaletteItem("edit-group", "Edit group", PaletteGroup.ACTIONS, here, Icons.Settings) { state.projects.groupDialog = GroupDialogRequest(group) },
    PaletteItem("group-settings", "Group settings", PaletteGroup.ACTIONS, "$here: Code Mode, languages", Icons.Settings) { state.extensions.openProjectSettings(group, ProjectSettingsSection.CODE_MODE) },
)

private fun runItem(state: AppState, entry: RunEntry, here: String) =
    PaletteItem("run", (if (entry.running) "Restart " else "Run ") + entry.name, PaletteGroup.ACTIONS, here, Icons.Play, shortcut = AppShortcut.RUN) { state.runs.run(entry.id) }
