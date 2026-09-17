/*
 * Copyright (C) 2025 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.settings.accessibility.textreading.ui

import android.Manifest
import android.content.Context
import android.view.Display
import android.view.DisplayInfo
import androidx.preference.Preference
import com.android.settings.R
import com.android.settings.accessibility.Flags
import com.android.settings.accessibility.TextReadingPreferenceFragment.EntryPoint
import com.android.settings.accessibility.TooltipSliderPreference
import com.android.settings.accessibility.extensions.isInSetupWizard
import com.android.settings.accessibility.shared.utils.shouldShowFocusRingsInSuw
import com.android.settings.accessibility.textreading.data.DisplaySizeDataStore
import com.android.settingslib.datastore.KeyValueStore
import com.android.settingslib.datastore.Permissions
import com.android.settingslib.display.DisplayDensityUtils
import com.android.settingslib.metadata.IntRangeValuePreference
import com.android.settingslib.metadata.MUSTPASS_SET
import com.android.settingslib.metadata.PreferenceAvailabilityProvider
import com.android.settingslib.metadata.PreferenceLifecycleContext
import com.android.settingslib.metadata.PreferenceLifecycleProvider
import com.android.settingslib.metadata.PreferenceMetadata
import com.android.settingslib.metadata.ReadWritePermit
import com.android.settingslib.metadata.SensitivityLevel
import com.android.settingslib.metadata.UI_ONLY_PREFERENCE
import com.android.settingslib.metadata.preferencesapi.Stability
import com.android.settingslib.widget.SliderPreference
import com.android.settingslib.widget.SliderPreferenceBinding
import com.google.android.material.slider.Slider
import java.text.NumberFormat

internal class DisplaySizePreference(
    context: Context,
    @EntryPoint private val entryPoint: Int,
    val isUiOnly: Boolean,
    private val displaySizeDataStore: DisplaySizeDataStore =
        if (context.resources.getBoolean(R.bool.config_independent_display_dpi_setting)) {
            DisplaySizeDataStore(
                context = context,
                displayDensityUtils =
                    DisplayDensityUtils(context) { info: DisplayInfo ->
                        info.displayId == Display.DEFAULT_DISPLAY
                    },
                entryPoint = entryPoint,
            )
        } else {
            DisplaySizeDataStore(context = context, entryPoint = entryPoint)
        },
) :
    IntRangeValuePreference,
    SliderPreferenceBinding,
    PreferenceLifecycleProvider,
    PreferenceAvailabilityProvider {

    override fun tags(context: Context): Array<String> {
        if (isUiOnly) {
            return arrayOf(UI_ONLY_PREFERENCE)
        }
        return arrayOf(MUSTPASS_SET)
    }

    override fun getReadPermissions(context: Context) = Permissions.EMPTY

    override fun getWritePermissions(context: Context) =
        Permissions.allOf(Manifest.permission.WRITE_SECURE_SETTINGS)

    override fun getReadPermit(context: Context, callingPid: Int, callingUid: Int) =
        ReadWritePermit.ALLOW

    override fun getWritePermit(
        context: Context,
        callingPid: Int,
        callingUid: Int,
    ): @ReadWritePermit Int {
        return ReadWritePermit.ALLOW
    }

    override val supportsWrite = true

    override val sensitivityLevel
        get() = SensitivityLevel.NO_SENSITIVITY

    private var percentFormat: NumberFormat? = null

    private val displaySizes by lazy { displaySizeDataStore.displaySizeData.value.values }

    private val delegate by lazy {
        DisplaySizeDelegate(displaySizeDataStore = displaySizeDataStore, dataStoreKey = KEY)
    }

    val displaySizePreview
        get() = delegate.sizePreview

    override val key: String
        get() = KEY

    override val purpose: Int
        get() = R.string.display_size_purpose

    override val title: Int
        get() = R.string.screen_zoom_title

    override val summary: Int
        get() = R.string.screen_zoom_short_summary

    override val keywords: Int
        get() = R.string.keywords_display_size

    override fun createWidget(context: Context): SliderPreference {
        val widget =
            if (context.isInSetupWizard()) {
                // Use TooltipSliderPreference in setup wizard for the temp fix for b/421323125.
                // TODO(b/407080818): Remove the setup wizard branch once we decouple SUW and
                // Settings, since the slider doesn't need to show a quick settings tooltip
                TooltipSliderPreference(context)
            } else {
                SliderPreference(context)
            }
        widget.apply {
            setIconStart(R.drawable.ic_remove_24dp)
            setIconStartContentDescription(R.string.screen_zoom_make_smaller_desc)
            setIconEnd(R.drawable.ic_add_24dp)
            setIconEndContentDescription(R.string.screen_zoom_make_larger_desc)
            setTickVisible(true)
            setDefaultValue(delegate.sizePreview.value.currentIndex)
            val onUpdateUi: (Int) -> Unit = { index ->
                if (Flags.enableDisplaySizeSliderStateDescription()) {
                    setSliderStateDescription(getSliderStateDescription(context, index))
                }
            }
            setExtraChangeListener { _, value, _ ->
                delegate.onValueChange(index = value.toInt(), onUpdateUi = onUpdateUi)
            }
            setExtraTouchListener(
                object : Slider.OnSliderTouchListener {
                    override fun onStartTrackingTouch(slider: Slider) {
                        delegate.onStartTrackingTouch()
                    }

                    override fun onStopTrackingTouch(slider: Slider) {
                        delegate.onStopTrackingTouch(slider.value.toInt())
                    }
                }
            )
        }
        return widget
    }

    override fun bind(preference: Preference, metadata: PreferenceMetadata) {
        super.bind(preference, metadata)
        // The PreferenceMetadata is persistent to allow GET/SET api to access the storage.
        // Set the preference widget to non-persistent to prevent it trying to save the value to
        // datastore while the user is dragging, or when we want to have some delay to show the
        // preview before committing the changes.
        preference as SliderPreference
        preference.run {
            isPersistent = false
            value = delegate.sizePreview.value.currentIndex
            if (Flags.enableDisplaySizeSliderStateDescription()) {
                setSliderStateDescription(getSliderStateDescription(context, value))
            }
            // This change makes the row that contains the "Display size" slider unable to be
            // focused, but allows the slider and its buttons to be focusable.
            if (shouldShowFocusRingsInSuw(context)) {
                isSelectable = false
            }
        }
    }

    override fun onStart(context: PreferenceLifecycleContext) {
        super.onStart(context)
        // This is needed to prevent slider value gets overwrites by [View#onRestoreInstanceState].
        // When the display size changed, it triggers the configuration changes. The
        // SliderPreference widget is not a persistent preference, hence when the data is
        // changed outside of Settings app while the display size slider is visible, the Slider
        // widget won't save the correct index when
        // [View#onSaveInstanceState] is called.
        context.findPreference<SliderPreference>(KEY)?.let { slider ->
            val currentValue = delegate.sizePreview.value.currentIndex
            if (context.resources.getBoolean(R.bool.config_independent_display_dpi_setting)) {
                slider.min = getMinValue(context)
                slider.max = getMaxValue(context)
            }
            slider.value = currentValue
            if (Flags.enableDisplaySizeSliderStateDescription()) {
                slider.setSliderStateDescription(
                    getSliderStateDescription(slider.context, currentValue)
                )
            }
        }
    }

    override fun getIncrementStep(context: Context): Int {
        return 1
    }

    override fun getMinValue(context: Context): Int {
        return 0
    }

    override fun getMaxValue(context: Context): Int {
        return displaySizes.size - 1
    }

    override fun storage(context: Context): KeyValueStore {
        return displaySizeDataStore
    }

    override val availabilityDescription = "The main display must be internal."

    override fun getAvailabilityStability() = Stability.UNSTABLE

    override fun isAvailable(context: Context) = context.display.isInternal

    internal fun getSliderStateDescription(context: Context, index: Int): String {
        val densityRatio = displaySizeDataStore.getDensityRatio(index)
        return formatStateDescription(context, densityRatio).toString()
    }

    private fun formatStateDescription(context: Context, densityRatio: Float): CharSequence {
        if (percentFormat == null) {
            percentFormat =
                NumberFormat.getPercentInstance(context.resources.configuration.locales.get(0))
        }
        return percentFormat!!.format(densityRatio)
    }

    companion object {
        const val KEY = "display_size"
    }
}
