/*
 * Copyright (C) 2017 The Android Open Source Project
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
 * limitations under the License
 */

package com.android.settings.password;

import static android.view.WindowManager.LayoutParams.FLAG_SECURE;

import static com.android.settings.password.ChooseLockPattern.ChooseLockPatternFragment.KEY_UI_STAGE;
import static com.android.settings.password.ChooseLockSettingsHelper.EXTRA_KEY_USE_EXPRESSIVE_STYLE;
import static com.android.settings.password.TestUtils.mouseClick;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.robolectric.RuntimeEnvironment.application;

import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.UserHandle;
import android.platform.test.annotations.EnableFlags;
import android.platform.test.flag.junit.SetFlagsRule;
import android.view.View;
import android.widget.Button;

import com.android.internal.widget.LockPatternUtils;
import com.android.internal.widget.LockPatternView;
import com.android.internal.widget.LockscreenCredential;
import com.android.settings.R;
import com.android.settings.flags.Flags;
import com.android.settings.password.ChooseLockPattern.ChooseLockPatternFragment;
import com.android.settings.password.ChooseLockPattern.IntentBuilder;
import com.android.settings.password.LockSettingsOnboardingProto.OnboardingAction;
import com.android.settings.password.LockSettingsOnboardingProto.OnboardingScreen;
import com.android.settings.password.metrics.LockSettingsOnboardingEvent;
import com.android.settings.password.metrics.LockSettingsOnboardingHelper;
import com.android.settings.testutils.shadow.ShadowUtils;

import com.google.android.setupcompat.partnerconfig.PartnerConfigHelper;
import com.google.android.setupcompat.template.FooterBarMixin;
import com.google.android.setupdesign.GlifLayout;
import com.google.testing.junit.testparameterinjector.TestParameter;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestParameterInjector;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.List;

@RunWith(RobolectricTestParameterInjector.class)
@Config(shadows = ShadowUtils.class)
public class ChooseLockPatternTest {
    @Rule
    public final SetFlagsRule mSetFlagsRule = new SetFlagsRule();

    @After
    public void tearDown() {
        PartnerConfigHelper.applyGlifExpressiveBundle = null;
        ChooseLockPatternFragment.setPatternInputClickSupportedForTesting(false);
    }

    @Test
    public void activityCreationTest() {
        // Basic test for activity created without crashing
        Robolectric.buildActivity(ChooseLockPattern.class, new IntentBuilder(application).build())
                .setup().get();
    }

    @Test
    public void intentBuilder_setPattern_shouldAddExtras() {
        Intent intent = new IntentBuilder(application)
                .setPattern(createPattern("1234"))
                .setUserId(123)
                .build();

        assertWithMessage("EXTRA_KEY_FORCE_VERIFY").that(intent
                .getBooleanExtra(ChooseLockSettingsHelper.EXTRA_KEY_FORCE_VERIFY, false))
                .isFalse();
        assertWithMessage("EXTRA_KEY_PASSWORD").that((LockscreenCredential) intent
                .getParcelableExtra(ChooseLockSettingsHelper.EXTRA_KEY_PASSWORD))
                .isEqualTo(createPattern("1234"));
        assertWithMessage("EXTRA_USER_ID").that(intent.getIntExtra(Intent.EXTRA_USER_ID, 0))
                .isEqualTo(123);
    }

    @Test
    public void intentBuilder_setPattern_shouldAddExtras_withExpressiveDesign() {
        TestUtils.setGlifExpressiveInPartnerConfigHelper();

        Intent intent = new IntentBuilder(application)
                .setPattern(createPattern("1234"))
                .setUserId(123)
                .build();

        assertWithMessage("EXTRA_KEY_USE_EXPRESSIVE_STYLE").that(
                        intent.getBooleanExtra(EXTRA_KEY_USE_EXPRESSIVE_STYLE, false))
                .isTrue();
    }

    @Test
    public void intentBuilder_setRequestGatekeeperPassword_shouldAddExtras() {
        Intent intent = new IntentBuilder(application)
                .setRequestGatekeeperPasswordHandle(true)
                .setUserId(123)
                .build();

        assertWithMessage("EXTRA_KEY_REQUEST_GK_PW").that(intent
                .getBooleanExtra(ChooseLockSettingsHelper.EXTRA_KEY_REQUEST_GK_PW_HANDLE, false))
                .isTrue();
        assertWithMessage("EXTRA_USER_ID")
                .that(intent.getIntExtra(Intent.EXTRA_USER_ID, 0))
                .isEqualTo(123);
    }

    @Test
    public void intentBuilder_setProfileToUnify_shouldAddExtras() {
        Intent intent = new IntentBuilder(application)
                .setProfileToUnify(23, LockscreenCredential.createNone())
                .build();

        assertWithMessage("EXTRA_KEY_UNIFICATION_PROFILE_ID").that(intent
                .getIntExtra(ChooseLockSettingsHelper.EXTRA_KEY_UNIFICATION_PROFILE_ID, 0))
                .isEqualTo(23);
        assertWithMessage("EXTRA_KEY_UNIFICATION_PROFILE_CREDENTIAL").that(
                (LockscreenCredential) intent.getParcelableExtra(
                        ChooseLockSettingsHelper.EXTRA_KEY_UNIFICATION_PROFILE_CREDENTIAL))
                .isNotNull();
    }

    @Config(qualifiers = "sw300dp")
    @Test
    public void smallScreens_shouldHideIcon() {
        ChooseLockPattern activity = createActivity(true);
        ChooseLockPatternFragment fragment = (ChooseLockPatternFragment)
                activity.getSupportFragmentManager().findFragmentById(R.id.main_content);

        View iconView = fragment.getView().findViewById(R.id.sud_layout_icon);
        assertThat(iconView.getVisibility()).isEqualTo(View.GONE);
    }

    @Test
    public void activity_shouldHaveSecureFlag() {
        final ChooseLockPattern activity = Robolectric.buildActivity(
                ChooseLockPattern.class, new IntentBuilder(application).build()).setup().get();
        final int flags = activity.getWindow().getAttributes().flags;
        assertThat(flags & FLAG_SECURE).isEqualTo(FLAG_SECURE);
    }

    @Test
    public void handleOnBackPressed_shouldPopulateOnboardingEvent() {
        ChooseLockPattern activity = createActivity(false);
        ChooseLockPatternFragment fragment = (ChooseLockPatternFragment)
                activity.getSupportFragmentManager().findFragmentById(R.id.main_content);
        LockSettingsOnboardingEvent event = new LockSettingsOnboardingEvent();
        fragment.mOnboardingHelper = new LockSettingsOnboardingHelper(event);
        fragment.mOnboardingHelper.setScreenId(OnboardingScreen.SCREEN_CHOOSE_LOCK_PATTERN_VALUE);
        fragment.mOnboardingHelper.setScreenStartTime(SystemClock.elapsedRealtime());

        activity.getOnBackPressedDispatcher().onBackPressed();

        assertThat(event.getScreenInfos()).hasSize(1);
        assertThat(event.getScreenInfos().get(0).getScreen()).isEqualTo(
                OnboardingScreen.SCREEN_CHOOSE_LOCK_PATTERN_VALUE);
        int[] actions = event.getScreenInfos().get(0).getActions();
        boolean hasCancelAction = false;
        for (int action : actions) {
            if (action == OnboardingAction.ACTION_CANCEL_VALUE) {
                hasCancelAction = true;
                break;
            }
        }
        assertThat(hasCancelAction).isTrue();
    }

    @Test
    public void headerText_shouldShowDrawYourPatternAgain_whenStageRequiresConfirmation(
            @TestParameter({
                "ConfirmWrong",
                "NeedToConfirm",
                "ChoiceConfirmed"
            }) String stageName) {
        ChooseLockPatternFragment.Stage stage = ChooseLockPatternFragment.Stage.valueOf(stageName);
        ChooseLockPattern activity = createActivity(true);
        ChooseLockPatternFragment fragment = (ChooseLockPatternFragment)
                activity.getSupportFragmentManager().findFragmentById(R.id.main_content);
        final GlifLayout layout = fragment.getView().findViewById(R.id.setup_wizard_layout);
        Bundle savedInstanceState = new Bundle();
        savedInstanceState.putInt(KEY_UI_STAGE, stage.ordinal());

        fragment.onViewCreated(layout, savedInstanceState);

        assertThat(layout.getHeaderText().toString()).isEqualTo(activity.getResources().getString(
                R.string.lockpassword_draw_your_pattern_again_header));
    }

    @Test
    public void clickMode_flowTest() {
        ChooseLockPatternFragment.setPatternInputClickSupportedForTesting(true);
        ChooseLockPattern activity = createActivity(false);
        ChooseLockPatternFragment fragment = (ChooseLockPatternFragment)
                activity.getSupportFragmentManager().findFragmentById(R.id.main_content);

        LockPatternView lockPatternView = activity.findViewById(R.id.lockPattern);

        final GlifLayout layout = fragment.getView().findViewById(R.id.setup_wizard_layout);
        final FooterBarMixin footerBarMixin = layout.getMixin(FooterBarMixin.class);
        final Button nextButton = footerBarMixin.getPrimaryButtonView();

        // Enter valid pattern
        mouseClick(lockPatternView, 0, 0);
        mouseClick(lockPatternView, 0, 1);
        mouseClick(lockPatternView, 1, 1);
        mouseClick(lockPatternView, 1, 0);
        ShadowLooper.idleMainLooper();

        // Click Next to move to verification
        nextButton.performClick();
        ShadowLooper.idleMainLooper();

        // Stage: NeedToConfirm
        assertThat(layout.getHeaderText().toString()).isEqualTo(activity.getString(
                R.string.lockpassword_draw_your_pattern_again_header));
        assertThat(layout.getDescriptionText().toString()).isEqualTo(activity.getString(
                R.string.lockpattern_need_to_confirm));

        // Confirm pattern
        mouseClick(lockPatternView, 0, 0);
        mouseClick(lockPatternView, 0, 1);
        mouseClick(lockPatternView, 1, 1);
        mouseClick(lockPatternView, 1, 0);
        ShadowLooper.idleMainLooper();

        // Click Confirm to trigger verification
        nextButton.performClick();
        ShadowLooper.idleMainLooper();

        // Stage: ChoiceConfirmed
        assertThat(nextButton.isEnabled()).isTrue();
        assertThat(nextButton.getText().toString()).isEqualTo(
                activity.getString(R.string.lockpattern_confirm_button_text));
        // Main header remains "Draw your pattern again" in this stage (based on updateStage logic)
        assertThat(layout.getHeaderText().toString()).isEqualTo(activity.getString(
                R.string.lockpassword_draw_your_pattern_again_header));
        // Subtitle/Description shows confirmation message
        assertThat(layout.getDescriptionText().toString()).isEqualTo(activity.getString(
                R.string.lockpattern_pattern_confirmed_header));
    }

    @Test
    public void clickMode_tooShortPattern() {
        ChooseLockPatternFragment.setPatternInputClickSupportedForTesting(true);
        ChooseLockPattern activity = createActivity(false);
        ChooseLockPatternFragment fragment = (ChooseLockPatternFragment)
                activity.getSupportFragmentManager().findFragmentById(R.id.main_content);

        LockPatternView lockPatternView = activity.findViewById(R.id.lockPattern);

        final GlifLayout layout = fragment.getView().findViewById(R.id.setup_wizard_layout);
        final FooterBarMixin footerBarMixin = layout.getMixin(FooterBarMixin.class);
        final Button nextButton = footerBarMixin.getPrimaryButtonView();

        // Enter only 3 cells (min is 4)
        mouseClick(lockPatternView, 0, 0);
        mouseClick(lockPatternView, 0, 1);
        mouseClick(lockPatternView, 1, 1);
        ShadowLooper.idleMainLooper();

        nextButton.performClick();
        ShadowLooper.idleMainLooper();

        // Stage: ChoiceTooShort
        assertThat(layout.getDescriptionText().toString()).contains(
                activity.getResources().getString(
                        R.string.lockpattern_recording_incorrect_too_short,
                        LockPatternUtils.MIN_LOCK_PATTERN_SIZE));
    }

    @Test
    @EnableFlags(Flags.FLAG_PATTERN_INPUT_CLICK_SUPPORT)
    public void clickMode_saveAndRestoreState() {
        ChooseLockPatternFragment.setPatternInputClickSupportedForTesting(true);
        org.robolectric.android.controller.ActivityController<ChooseLockPattern> controller =
                Robolectric.buildActivity(ChooseLockPattern.class,
                        new IntentBuilder(application).build());
        ChooseLockPattern activity = controller.setup().get();

        LockPatternView lockPatternView = activity.findViewById(R.id.lockPattern);

        // 1. Click first two cells
        mouseClick(lockPatternView, 0, 0);
        mouseClick(lockPatternView, 0, 1);
        ShadowLooper.idleMainLooper();

        // 2. Save state and destroy activity
        Bundle bundle = new Bundle();
        controller.pause().saveInstanceState(bundle).stop().destroy();

        // 3. Recreate activity from saved state
        controller = Robolectric.buildActivity(ChooseLockPattern.class,
                new IntentBuilder(application).build());
        activity = controller.setup(bundle).get();
        ShadowLooper.idleMainLooper();

        // 4. Verify stage is restored
        final GlifLayout layout = activity.findViewById(R.id.setup_wizard_layout);
        assertThat(layout.getDescriptionText().toString()).isEqualTo(activity.getString(
                R.string.lockpassword_choose_your_pattern_description));

        // 5. Intercept pattern listener to verify accumulated pattern
        lockPatternView = activity.findViewById(R.id.lockPattern);
        LockPatternView.OnPatternListener mockListener = mock(
                LockPatternView.OnPatternListener.class);
        lockPatternView.setOnPatternListener(mockListener);
        ArgumentCaptor<List<LockPatternView.Cell>> patternCaptor = ArgumentCaptor.forClass(
                List.class);

        // 6. Complete the pattern with two more clicks
        mouseClick(lockPatternView, 1, 1);
        mouseClick(lockPatternView, 1, 0);
        ShadowLooper.idleMainLooper();

        // 7. Verify the pattern returned by the callback contains all 4 cells
        verify(mockListener, atLeastOnce()).onPatternCellAdded(patternCaptor.capture(),
                eq(LockPatternView.InputMode.Click));
        List<LockPatternView.Cell> lastPattern = patternCaptor.getValue();
        assertThat(lastPattern).containsExactly(
                LockPatternView.Cell.of(0, 0),
                LockPatternView.Cell.of(0, 1),
                LockPatternView.Cell.of(1, 1),
                LockPatternView.Cell.of(1, 0)).inOrder();
    }

    private ChooseLockPattern createActivity(boolean addFingerprintExtra) {
        return Robolectric.buildActivity(
                ChooseLockPattern.class,
                new IntentBuilder(application)
                        .setUserId(UserHandle.myUserId())
                        .setForFingerprint(addFingerprintExtra)
                        .build())
                .setup().get();
    }

    @Test
    public void onChosenLockSaveFinished_shouldPopulateOnboardingEvent() {
        LockSettingsOnboardingEvent event = new LockSettingsOnboardingEvent();
        Intent intent = new IntentBuilder(application)
                .setUserId(UserHandle.myUserId())
                .build();
        intent.putExtra(LockSettingsOnboardingHelper.EXTRA_KEY_ONBOARDING_EVENT, event);

        ChooseLockPattern activity = Robolectric.buildActivity(ChooseLockPattern.class, intent)
                .setup().get();
        ChooseLockPatternFragment fragment = (ChooseLockPatternFragment)
                activity.getSupportFragmentManager().findFragmentById(R.id.main_content);

        fragment.onChosenLockSaveFinished(false, null);

        assertThat(event.getScreenInfos()).hasSize(1);
    }

    private LockscreenCredential createPattern(String patternString) {
        final byte gridSize = LockPatternUtils.PATTERN_SIZE_DEFAULT;
        return LockscreenCredential.createPattern(
                LockPatternUtils.byteArrayToPattern(patternString.getBytes(), gridSize), gridSize);
    }
}
