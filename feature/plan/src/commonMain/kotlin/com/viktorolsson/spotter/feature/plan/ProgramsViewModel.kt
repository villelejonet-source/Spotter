package com.viktorolsson.spotter.feature.plan

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.viktorolsson.spotter.core.data.AppErrors
import com.viktorolsson.spotter.core.data.Failure
import com.viktorolsson.spotter.core.data.launchReporting
import com.viktorolsson.spotter.core.data.repository.ExerciseRepository
import com.viktorolsson.spotter.core.data.repository.HistoryRepository
import com.viktorolsson.spotter.core.data.repository.PlanRepository
import com.viktorolsson.spotter.core.data.repository.UserPreferencesRepository
import com.viktorolsson.spotter.core.data.repository.UserProfileRepository
import com.viktorolsson.spotter.core.engine.GeneratedPlan
import com.viktorolsson.spotter.core.engine.KnownLifts
import com.viktorolsson.spotter.core.engine.PlanGenerator
import com.viktorolsson.spotter.core.engine.PlanInput
import com.viktorolsson.spotter.core.engine.suitedPrograms
import com.viktorolsson.spotter.core.model.EffortScale
import com.viktorolsson.spotter.core.model.Program
import com.viktorolsson.spotter.core.model.UserProfile
import com.viktorolsson.spotter.core.model.program
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

data class ProgramsUiState(
    val loading: Boolean = true,
    /** Null when onboarding was skipped: the cards are read-only until the questionnaire is done. */
    val profile: UserProfile? = null,
    /** The active plan's program; null without a plan or for a 5-day mix or custom plan. */
    val current: Program? = null,
    val suited: Set<Program> = emptySet(),
)

/** Every program as a card, marked against the saved profile and the active plan. */
class ProgramsViewModel(
    profileRepository: UserProfileRepository,
    planRepository: PlanRepository,
) : ViewModel() {
    val uiState: StateFlow<ProgramsUiState> = combine(profileRepository.observe(), planRepository.observeActivePlan()) { profile, plan ->
        ProgramsUiState(
            loading = false,
            profile = profile,
            current = plan?.program(),
            suited = profile?.let(::suitedPrograms).orEmpty(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProgramsUiState())
}

data class ProgramPreviewUiState(
    val program: Program,
    val generated: GeneratedPlan? = null,
    /** Nothing logged to start from: weights are estimated from the profile. */
    val estimated: Boolean = false,
    val effortScale: EffortScale = EffortScale.OFF,
    val saving: Boolean = false,
)

/**
 * The plan a program would give, built from the saved profile (no questionnaire), and the
 * switch to it. Starting weights come from the lifts already logged, whatever program they were for.
 */
class ProgramPreviewViewModel(
    savedStateHandle: SavedStateHandle,
    private val profileRepository: UserProfileRepository,
    private val planRepository: PlanRepository,
    private val exerciseRepository: ExerciseRepository,
    private val historyRepository: HistoryRepository,
    preferencesRepository: UserPreferencesRepository,
    private val clock: Clock,
    private val errors: AppErrors,
) : ViewModel() {
    private val program = Program.valueOf(savedStateHandle.toRoute<ProgramPreviewRoute>().program)
    private val _uiState = MutableStateFlow(ProgramPreviewUiState(program))
    val uiState: StateFlow<ProgramPreviewUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launchReporting(errors, Failure.ACTION) {
            preferencesRepository.preferences.collect { prefs -> _uiState.update { it.copy(effortScale = prefs.effortScale) } }
        }
        viewModelScope.launchReporting(errors, Failure.ACTION) {
            val profile = profileRepository.get() ?: return@launchReporting
            val library = exerciseRepository.observeAll().first()
            val logged = historyRepository.knownLifts()
            val generated = withContext(Dispatchers.Default) {
                PlanGenerator().generate(
                    PlanInput(
                        profile = profile,
                        library = library,
                        today = clock.todayIn(TimeZone.currentSystemDefault()),
                        now = clock.now(),
                        knownLifts = KnownLifts(logged = logged),
                        program = program,
                    ),
                )
            }
            _uiState.update { it.copy(generated = generated, estimated = logged.isEmpty()) }
        }
    }

    /** Makes the previewed plan the active one; history stays. */
    fun switch(onDone: () -> Unit) = viewModelScope.launchReporting(errors, Failure.SAVE) {
        val state = _uiState.value
        val plan = state.generated?.plan ?: return@launchReporting
        if (state.saving) return@launchReporting
        _uiState.update { it.copy(saving = true) }
        try {
            planRepository.saveAsActive(plan)
        } catch (e: Throwable) {
            // The snackbar says it failed; the button works again so it can be retried.
            _uiState.update { it.copy(saving = false) }
            throw e
        }
        onDone()
    }
}
