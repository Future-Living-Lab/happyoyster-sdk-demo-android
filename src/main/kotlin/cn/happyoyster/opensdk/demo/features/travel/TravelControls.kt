package cn.happyoyster.opensdk.demo.features.travel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.happyoyster.opensdk.AdventureCommand
import cn.happyoyster.opensdk.CreationModelValue
import cn.happyoyster.opensdk.ModeValue
import cn.happyoyster.opensdk.TravelStatusValue
import cn.happyoyster.opensdk.demo.R
import cn.happyoyster.opensdk.demo.app.ActiveTravel
import cn.happyoyster.opensdk.demo.app.DemoTravelTransition
import cn.happyoyster.opensdk.demo.app.ScriptListDrafts
import cn.happyoyster.opensdk.demo.app.ScriptListPreset
import cn.happyoyster.opensdk.demo.app.canSendText
import cn.happyoyster.opensdk.demo.app.isValidAdventureInstruction
import cn.happyoyster.opensdk.demo.app.supportsText
import cn.happyoyster.opensdk.demo.ui.DemoButton
import cn.happyoyster.opensdk.demo.ui.DemoCard
import cn.happyoyster.opensdk.demo.ui.DemoDialog
import cn.happyoyster.opensdk.demo.ui.SdkDemoSuccessColor
import cn.happyoyster.opensdk.demo.ui.DemoOutlinedButton
import cn.happyoyster.opensdk.demo.ui.ScriptListPresetPicker
import cn.happyoyster.opensdk.demo.ui.StatusBadge

@Composable
internal fun TravelControls(
    modifier: Modifier,
    travel: ActiveTravel,
    status: TravelStatusValue?,
    pausing: Boolean,
    transition: DemoTravelTransition,
    recovering: Boolean,
    ending: Boolean,
    instructText: String,
    sendingInstruct: Boolean,
    rewindToSec: String,
    scriptListPresets: List<ScriptListPreset>,
    updateScriptPresetId: String?,
    updateScriptDraft: String,
    updatingScript: Boolean,
    onInstructChange: (String) -> Unit,
    onRewindChange: (String) -> Unit,
    onCommand: (AdventureCommand, Boolean) -> Boolean,
    onSendInstruct: () -> Unit,
    onUpdatePresetSelect: (ScriptListPreset) -> Unit,
    onUpdateScriptDraftChange: (String) -> Unit,
    onUpdateScript: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRewind: () -> Unit,
    onEnd: () -> Unit,
) {
    val isDirecting = travel.data.mode == ModeValue.Directing
    val isActing = travel.data.mode == ModeValue.Acting
    val isAdventure = travel.data.mode == ModeValue.Adventure
    val canSubmit = !pausing && !recovering && !ending && !sendingInstruct && travel.data.canSendText(status)
    var instructionOpen by rememberSaveable { mutableStateOf(false) }
    TravelStage(
        modifier = modifier,
        travel = travel,
        toolbar = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val running = status == TravelStatusValue.Running && !pausing && !recovering
                Column(Modifier.weight(1f)) {
                    StatusBadge(
                        label = travelStatusText(pausing, recovering, status),
                        color = if (running) SdkDemoSuccessColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    travel.data.maxExperienceTimeSec?.let {
                        Text(
                            stringResource(R.string.travel_duration_short, it),
                            modifier = Modifier.padding(start = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (isAdventure && travel.data.supportsText) {
                    DemoButton(onClick = { instructionOpen = true }, enabled = !ending) {
                        Text(stringResource(R.string.travel_instruction_open))
                    }
                }
                DemoOutlinedButton(onClick = onEnd, enabled = !ending) {
                    Text(stringResource(R.string.end_travel), color = MaterialTheme.colorScheme.error)
                }
            }
        },
    ) { panelHeight ->
        if (transition.uncertain) Text(stringResource(R.string.travel_transition_uncertain))
        if (isAdventure) {
            AdventureControls(
                panelHeight = panelHeight,
                running = status == TravelStatusValue.Running && !ending,
                onCommand = onCommand,
            )
        }
        if (isDirecting || isActing) {
            PlaybackControls(
                isDirecting = isDirecting,
                version = travel.data.version,
                status = status,
                ending = ending,
                transition = transition,
                rewindToSec = rewindToSec,
                onRewindChange = onRewindChange,
                onPause = onPause,
                onResume = onResume,
                onRewind = onRewind,
            )
        }
        if (isDirecting && travel.data.creationModel == CreationModelValue.ScriptList) {
            // ScriptList replaces all 45 acts through update-script.
            Text(
                text = stringResource(R.string.script_list_instruct_disabled),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.script_list_update_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ScriptListPresetPicker(
                presets = scriptListPresets,
                selectedPresetId = updateScriptPresetId,
                onSelect = onUpdatePresetSelect,
                modifier = Modifier.fillMaxWidth(),
            )
            val updateDraftValid = ScriptListDrafts.isValidFullUpdateDraft(updateScriptDraft)
            OutlinedTextField(
                value = updateScriptDraft,
                onValueChange = onUpdateScriptDraftChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp),
                minLines = 6,
                maxLines = 10,
                isError = updateScriptDraft.isNotBlank() && !updateDraftValid,
                label = { Text(stringResource(R.string.script_list_editor_label)) },
                supportingText = {
                    Text(
                        stringResource(
                            if (updateDraftValid) {
                                R.string.update_script_editor_help
                            } else {
                                R.string.update_script_editor_invalid
                            },
                        ),
                    )
                },
            )
            DemoButton(
                onClick = onUpdateScript,
                enabled = updateDraftValid && transition.canUpdateScript(status, ending, updatingScript),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(
                        if (updatingScript) R.string.update_script_updating else R.string.update_script_button,
                    ),
                )
            }
        } else if (!isAdventure && travel.data.supportsText) {
            OutlinedTextField(
                value = instructText,
                onValueChange = onInstructChange,
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 5,
                label = { Text(stringResource(R.string.directing_instruct)) },
            )
            DemoButton(
                onClick = onSendInstruct,
                enabled = canSubmit && instructText.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.send_instruct))
            }
        }
    }
    if (instructionOpen && isAdventure && travel.data.supportsText) {
        AdventureInstructionDialog(
            text = instructText,
            onChange = onInstructChange,
            canSubmit = canSubmit,
            onDismiss = { instructionOpen = false },
            onSend = {
                onSendInstruct()
                instructionOpen = false
            },
        )
    }
}

@Composable
private fun AdventureInstructionDialog(
    text: String,
    onChange: (String) -> Unit,
    canSubmit: Boolean,
    onDismiss: () -> Unit,
    onSend: () -> Unit,
) {
    DemoDialog(onDismissRequest = onDismiss) {
        DemoCard {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val valid = text.isValidAdventureInstruction()
                val tooLong = text.isNotBlank() && !valid
                OutlinedTextField(
                    value = text,
                    onValueChange = onChange,
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 5,
                    label = { Text(stringResource(R.string.travel_text_instruction)) },
                    isError = tooLong,
                    supportingText = if (tooLong) {
                        { Text(stringResource(R.string.adventure_instruction_too_long)) }
                    } else null,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                    DemoButton(onClick = onSend, enabled = canSubmit && valid) {
                        Text(stringResource(R.string.send_instruct))
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackControls(
    isDirecting: Boolean,
    version: String,
    status: TravelStatusValue?,
    ending: Boolean,
    transition: DemoTravelTransition,
    rewindToSec: String,
    onRewindChange: (String) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRewind: () -> Unit,
) {
    val supportsPauseResume = version.trim().equals(if (isDirecting) "storyV2" else "actingV2", ignoreCase = true)
    val pausing = transition.operation == DemoTravelTransition.Operation.Pause
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DemoButton(
            onClick = onPause,
            enabled = supportsPauseResume && !ending && transition.canStart(DemoTravelTransition.Operation.Pause, status),
            modifier = Modifier.weight(1f),
        ) {
            Text(
                stringResource(
                    if (pausing) R.string.travel_status_pausing else R.string.pause,
                ),
            )
        }
        DemoButton(
            onClick = onResume,
            enabled = supportsPauseResume && !ending && transition.canStart(DemoTravelTransition.Operation.Resume, status),
            modifier = Modifier.weight(1f),
        ) {
            Text(stringResource(
                if (transition.operation == DemoTravelTransition.Operation.Resume) {
                    R.string.travel_status_recovering
                } else R.string.resume,
            ))
        }
    }
    if (isDirecting) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val rewindSecValid = rewindToSec.isValidRewindToSecInput()
        OutlinedTextField(
            value = rewindToSec,
            enabled = transition.operation == null,
            onValueChange = onRewindChange,
            modifier = Modifier.weight(1f),
            label = { Text(stringResource(R.string.rewind_sec)) },
            singleLine = true,
            isError = rewindToSec.isNotBlank() && !rewindSecValid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            supportingText = { Text(stringResource(R.string.rewind_sec_hint)) },
        )
        DemoButton(
            onClick = onRewind,
            enabled = supportsPauseResume && !ending && rewindSecValid && transition.canStart(DemoTravelTransition.Operation.Rewind, status),
        ) {
            Text(stringResource(
                if (transition.operation == DemoTravelTransition.Operation.Rewind) {
                    R.string.travel_status_recovering
                } else R.string.rewind,
            ))
        }
    }
}

@Composable
private fun travelStatusText(pausing: Boolean, recovering: Boolean, status: TravelStatusValue?): String =
    when {
        pausing -> stringResource(R.string.travel_status_pausing)
        recovering -> stringResource(R.string.travel_status_recovering)
        status == null || status == TravelStatusValue.Init -> stringResource(R.string.travel_status_init)
        status == TravelStatusValue.Pending -> stringResource(R.string.travel_status_pending)
        status == TravelStatusValue.Running -> stringResource(R.string.travel_status_running)
        status == TravelStatusValue.Paused -> stringResource(R.string.travel_status_paused)
        else -> status.rawValue
    }

/** rewindToSec must be a positive multiple of 4 per SDK / server contract. */
private fun String.isValidRewindToSecInput(): Boolean {
    val value = trim().toDoubleOrNull() ?: return false
    return value > 0.0 && value % 4.0 == 0.0
}
