/*
 * Copyright (C) 2015 The Android Open Source Project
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

package com.android.settings.biometrics.fingerprint;


import static android.app.admin.DevicePolicyIdentifiers.KEYGUARD_DISABLED_FEATURES_POLICY;
import static android.app.admin.DevicePolicyResources.Strings.Settings.FINGERPRINT_UNLOCK_DISABLED_EXPLANATION;
import static android.app.admin.DevicePolicyResources.Strings.Settings.WORK_PROFILE_FINGERPRINT_LAST_DELETE_MESSAGE;
import static android.app.admin.DevicePolicyResources.UNDEFINED;
import static android.hardware.biometrics.Flags.screenOffUnlockUdfps;
import static android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
import static android.view.accessibility.AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED;

import static com.android.settings.Utils.SETTINGS_PACKAGE_NAME;
import static com.android.settings.Utils.isPrivateProfile;
import static com.android.settings.biometrics.BiometricEnrollBase.BIOMETRIC_AUTH_REQUEST;
import static com.android.settings.biometrics.BiometricEnrollBase.EXTRA_FROM_SETTINGS_SUMMARY;
import static com.android.settings.biometrics.BiometricEnrollBase.EXTRA_KEY_CHALLENGE;
import static com.android.settings.core.BasePreferenceController.AVAILABLE;
import static com.android.settings.core.BasePreferenceController.CONDITIONALLY_UNAVAILABLE;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.app.admin.DevicePolicyManager;
import android.app.admin.PolicyEnforcementInfo;
import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ResourceId;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.hardware.fingerprint.Fingerprint;
import android.hardware.fingerprint.FingerprintManager;
import android.hardware.fingerprint.FingerprintSensorPropertiesInternal;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.UserHandle;
import android.os.UserManager;
import android.text.InputFilter;
import android.text.Spanned;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.ImeAwareEditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.appcompat.app.AlertDialog;
import androidx.preference.Preference;
import androidx.preference.Preference.OnPreferenceChangeListener;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceScreen;
import androidx.preference.PreferenceViewHolder;
import androidx.preference.TwoStatePreference;

import com.android.internal.widget.LockPatternUtils;
import com.android.settings.R;
import com.android.settings.SubSettings;
import com.android.settings.Utils;
import com.android.settings.biometrics.BiometricEnrollBase;
import com.android.settings.biometrics.BiometricUtils;
import com.android.settings.biometrics.BiometricsOnboardingProto;
import com.android.settings.biometrics.GatekeeperPasswordProvider;
import com.android.settings.biometrics.IdentityCheckBiometricErrorDialog;
import com.android.settings.biometrics.fingerprint.feature.ChallengeGeneratedInvoker;
import com.android.settings.biometrics.fingerprint.feature.FingerprintExtPreferencesProvider;
import com.android.settings.biometrics.fingerprint.feature.PrimarySwitchIntentPreference;
import com.android.settings.biometrics.metrics.BiometricsLogger;
import com.android.settings.core.SettingsBaseActivity;
import com.android.settings.core.instrumentation.InstrumentedDialogFragment;
import com.android.settings.dashboard.DashboardFragment;
import com.android.settings.flags.Flags;
import com.android.settings.msds.MSDLPlayerWrapper;
import com.android.settings.overlay.FeatureFactory;
import com.android.settings.password.ChooseLockGeneric;
import com.android.settings.password.ChooseLockSettingsHelper;
import com.android.settings.password.ConfirmDeviceCredentialActivity;
import com.android.settings.search.BaseSearchIndexProvider;
import com.android.settingslib.HelpUtils;
import com.android.settingslib.RestrictedLockUtils;
import com.android.settingslib.RestrictedLockUtilsInternal;
import com.android.settingslib.RestrictedPreference;
import com.android.settingslib.RestrictedSwitchPreference;
import com.android.settingslib.core.AbstractPreferenceController;
import com.android.settingslib.search.SearchIndexable;
import com.android.settingslib.transition.SettingsTransitionHelper;
import com.android.settingslib.widget.ButtonPreference;
import com.android.settingslib.widget.FooterPreference;
import com.android.settingslib.widget.SettingsThemeHelper;
import com.android.settingslib.widget.TwoTargetPreference;

import com.google.android.msdl.data.model.MSDLToken;
import com.google.android.setupdesign.util.DeviceHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

/**
 * Settings screen for fingerprints
 */
// LINT.IfChange
public class FingerprintSettings extends SubSettings {

    private static final String TAG = "FingerprintSettings";

    private static final long LOCKOUT_DURATION = 30000; // time we have to wait for fp to reset, ms

    private static final int RESULT_FINISHED = BiometricEnrollBase.RESULT_FINISHED;
    private static final int RESULT_TIMEOUT = BiometricEnrollBase.RESULT_TIMEOUT;

    @Override
    public Intent getIntent() {
        Intent modIntent = new Intent(super.getIntent());
        modIntent.putExtra(EXTRA_SHOW_FRAGMENT, FingerprintSettingsFragment.class.getName());
        return modIntent;
    }

    @Override
    protected boolean isValidFragment(String fragmentName) {
        if (FingerprintSettingsFragment.class.getName().equals(fragmentName)) return true;
        return false;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final int userId = getIntent().getIntExtra(Intent.EXTRA_USER_ID, UserHandle.myUserId());
        CharSequence msg = getText(isPrivateProfile(userId, this)
                ? R.string.private_space_fingerprint_unlock_title
                : R.string.security_settings_fingerprint_preference_title);
        setTitle(msg);
    }

    /**
     * @param context
     * @return true if the Fingerprint hardware is detected.
     */
    public static boolean isFingerprintHardwareDetected(Context context) {
        FingerprintManager manager = Utils.getFingerprintManagerOrNull(context);
        boolean isHardwareDetected = false;
        if (manager == null) {
            Log.d(TAG, "FingerprintManager is null");
        } else {
            isHardwareDetected = manager.isHardwareDetected();
            Log.d(TAG, "FingerprintManager is not null. Hardware detected: " + isHardwareDetected);
        }
        return manager != null && isHardwareDetected;
    }


    /**
     *
     */
    @SearchIndexable
    public static class FingerprintSettingsFragment extends DashboardFragment
            implements OnPreferenceChangeListener, FingerprintPreference.OnDeleteClickListener {

        public static final BaseSearchIndexProvider SEARCH_INDEX_DATA_PROVIDER =
                new BaseSearchIndexProvider(R.xml.security_settings_fingerprint) {

                    @Override
                    protected boolean isPageSearchEnabled(Context context) {
                        return super.isPageSearchEnabled(context) &&
                                hasEnrolledFingerprints(context);
                    }

                    @Override
                    public List<AbstractPreferenceController>
                            createPreferenceControllers(Context context) {
                        return createThePreferenceControllers(context);
                    }

                    private boolean hasEnrolledFingerprints(Context context) {
                        final FingerprintManager fingerprintManager =
                                Utils.getFingerprintManagerOrNull(context);
                        if (fingerprintManager != null) {
                            return fingerprintManager.hasEnrolledTemplates(UserHandle.myUserId());
                        }
                        return false;
                    }
                };

        private static List<AbstractPreferenceController> createThePreferenceControllers(Context
                context) {
            final List<AbstractPreferenceController> controllers = new ArrayList<>();
            FingerprintManager manager = Utils.getFingerprintManagerOrNull(context);
            if (manager == null || !manager.isHardwareDetected()) {
                return null;
            }
            List<FingerprintSensorPropertiesInternal> sensorProperties =
                    manager.getSensorPropertiesInternal();
            boolean isUdfps = false;
            for (FingerprintSensorPropertiesInternal prop : sensorProperties) {
                if (prop.isAnyUdfpsType()) {
                    isUdfps = true;
                    break;
                }
            }
            if (!isUdfps && context.getResources().getBoolean(
                    org.lineageos.platform.internal.R.bool.config_fingerprintWakeAndUnlock)) {
                controllers.add(
                        new FingerprintUnlockCategoryController(
                                context,
                                KEY_FINGERPRINT_UNLOCK_CATEGORY
                        ));
                controllers.add(
                        new FingerprintSettingsRequireScreenOnToAuthPreferenceController(
                                context,
                                KEY_REQUIRE_SCREEN_ON_TO_AUTH
                        ));
            } else if (screenOffUnlockUdfps()) {
                controllers.add(
                        new FingerprintUnlockCategoryController(
                                context,
                                KEY_FINGERPRINT_UNLOCK_CATEGORY
                        ));
                controllers.add(
                        new FingerprintSettingsScreenOffUnlockUdfpsPreferenceController(
                                context,
                                KEY_SCREEN_OFF_FINGERPRINT_UNLOCK
                        ));
            } else if (getExtPreferenceProvider(context).getSize() > 0) {
                controllers.add(
                        new FingerprintUnlockCategoryController(
                                context,
                                KEY_FINGERPRINT_UNLOCK_CATEGORY
                        ));
            }
            controllers.add(new FingerprintsEnrolledCategoryPreferenceController(context,
                    KEY_FINGERPRINTS_ENROLLED_CATEGORY));
            return controllers;
        }

        private static class FooterColumn {
            CharSequence mTitle = null;
            CharSequence mLearnMoreOverrideText = null;
            View.OnClickListener mLearnMoreClickListener = null;
        }

        private static final int RESET_HIGHLIGHT_DELAY_MS = 500;

        private static final String TAG = "FingerprintSettings";
        private static final String KEY_FINGERPRINT_ITEM_PREFIX = "key_fingerprint_item";

        private static final String KEY_FINGERPRINT_CHECK_ENROLLED =
                "key_fingerprint_check_enrolled";
        @VisibleForTesting
        static final String KEY_FINGERPRINT_ADD = "key_fingerprint_add";
        @VisibleForTesting
        static final String KEY_FINGERPRINT_ADD_EXPRESSIVE = "key_fingerprint_add_expressive";
        private static final String KEY_FINGERPRINT_ENABLE_KEYGUARD_TOGGLE =
                "fingerprint_enable_keyguard_toggle";
        private static final String KEY_LAUNCHED_CONFIRM = "launched_confirm";
        private static final String KEY_DELAY_RETRY_FINGERPRINT_FOR_LOCKOUT_RESET =
                "delay_retry_fingerprint_for_lockout_reset";
        private static final String KEY_HAS_FIRST_ENROLLED = "has_first_enrolled";
        private static final String KEY_IS_ENROLLING = "is_enrolled";
        private static final String KEY_IS_LAUNCHING_EXT_PREF = "is_launching_ext_pref";
        private static final String KEY_HAS_RUN_CHALLENGE_INVOKER = "has_run_challenge_invoker";
        @VisibleForTesting
        static final String KEY_REQUIRE_SCREEN_ON_TO_AUTH =
                "security_settings_require_screen_on_to_auth";
        @VisibleForTesting
        static final String KEY_SCREEN_OFF_FINGERPRINT_UNLOCK =
                "security_settings_screen_off_unlock_udfps";
        private static final String KEY_FINGERPRINTS_ENROLLED_CATEGORY =
                "security_settings_fingerprints_enrolled";
        @VisibleForTesting
        static final String KEY_FINGERPRINT_UNLOCK_CATEGORY =
                "security_settings_fingerprint_unlock_category";
        private static final String KEY_FINGERPRINT_UNLOCK_FOOTER =
                "security_settings_fingerprint_footer";
        private static final String KEY_FINGERPRINT_DESCRIPTION =
                "security_settings_fingerprint_description";
        private static final String KEY_BIOMETRICS_AUTHENTICATION_REQUESTED =
                "biometrics_authentication_requested";
        private static final String KEY_BIOMETRICS_USE_FINGERPRINT_TO_CATEGORY =
                "biometric_settings_use_fingerprint_to";
        @VisibleForTesting static final String KEY_GK_PW_HANDLE =
                "gk_pw_handle";

        private static final int MSG_REFRESH_FINGERPRINT_TEMPLATES = 1000;
        private static final int MSG_FINGER_AUTH_SUCCESS = 1001;
        private static final int MSG_FINGER_AUTH_FAIL = 1002;
        private static final int MSG_FINGER_AUTH_ERROR = 1003;
        private static final int MSG_FINGER_AUTH_HELP = 1004;
        private static final int MSG_RELOAD_FINGERPRINT_TEMPLATES = 1005;

        private static final int CONFIRM_REQUEST = 101;
        @VisibleForTesting
        static final int CHOOSE_LOCK_GENERIC_REQUEST = 102;
        @VisibleForTesting
        static final int ADD_FINGERPRINT_REQUEST = 10;
        private static final int AUTO_ADD_FIRST_FINGERPRINT_REQUEST = 11;
        /** For launching extern preferences coming from FingerprintExtPreferencesProvider */
        private static final int LAUNCH_EXT_PREF_REQUEST = 12;
        private static final int RETRY_FINGERPRINT_DELAY_FOR_LOCKOUT_RESET_MS = 100;

        protected static final boolean DEBUG = false;

        private List<AbstractPreferenceController> mControllers;
        private FingerprintUnlockCategoryController
                mFingerprintUnlockCategoryPreferenceController;
        @VisibleForTesting
        public FingerprintSettingsRequireScreenOnToAuthPreferenceController
                mRequireScreenOnToAuthPreferenceController;
        private FingerprintSettingsScreenOffUnlockUdfpsPreferenceController
                mScreenOffUnlockUdfpsPreferenceController;
        private Preference mAddFingerprintPreference;
        private RestrictedSwitchPreference mRequireScreenOnToAuthPreference;
        private RestrictedSwitchPreference mScreenOffUnlockUdfpsPreference;
        private PreferenceCategory mFingerprintsEnrolledCategory;
        private PreferenceCategory mFingerprintUnlockCategory;
        private PreferenceCategory mFingerprintUnlockFooter;

        private FingerprintManager mFingerprintManager;
        private FingerprintUpdater mFingerprintUpdater;
        private List<FingerprintSensorPropertiesInternal> mSensorProperties;
        private boolean mInFingerprintLockout;
        private byte[] mToken;
        private boolean mLaunchedConfirm;
        private boolean mBiometricsAuthenticationRequested;
        private boolean mHasFirstEnrolled = true;
        private Drawable mHighlightDrawable;
        private int mUserId;
        private final List<FooterColumn> mFooterColumns = new ArrayList<>();
        private boolean mIsEnrolling;
        private boolean mDelayRetryFingerprintForLockoutReset;
        /** SaveInstance key if we are waiting activity result from a extension preference */
        @NonNull private String mLaunchedExtPrefKey = "";
        /** key list for changing visibility */
        @NonNull private final ArrayList<String> mExtPrefKeys = new ArrayList<>();
        /** Use to make sure ChallengeGeneratedInvokers have been run */
        private boolean mHasRunChallengeInvoker = false;

        private long mChallenge;
        private long mGkPwHandle;

        private static final String TAG_AUTHENTICATE_SIDECAR = "authenticate_sidecar";
        private static final String TAG_REMOVAL_SIDECAR = "removal_sidecar";
        private FingerprintAuthenticateSidecar mAuthenticateSidecar;
        private FingerprintRemoveSidecar mRemovalSidecar;
        private HashMap<Integer, String> mFingerprintsRenaming;

        @Nullable
        private UdfpsEnrollCalibrator mCalibrator;

        private boolean mIsExpressiveThemeStyle;

        FingerprintAuthenticateSidecar.Listener mAuthenticateListener =
                new FingerprintAuthenticateSidecar.Listener() {
                    @Override
                    public void onAuthenticationSucceeded(
                            FingerprintManager.AuthenticationResult result) {
                        int fingerId = result.getFingerprint().getBiometricId();
                        mHandler.obtainMessage(MSG_FINGER_AUTH_SUCCESS, fingerId, 0).sendToTarget();
                    }

                    @Override
                    public void onAuthenticationFailed() {
                        mHandler.obtainMessage(MSG_FINGER_AUTH_FAIL).sendToTarget();
                    }

                    @Override
                    public void onAuthenticationError(int errMsgId, CharSequence errString) {
                        mHandler.obtainMessage(MSG_FINGER_AUTH_ERROR, errMsgId, 0, errString)
                                .sendToTarget();
                    }

                    @Override
                    public void onAuthenticationHelp(int helpMsgId, CharSequence helpString) {
                        mHandler.obtainMessage(MSG_FINGER_AUTH_HELP, helpMsgId, 0, helpString)
                                .sendToTarget();
                    }
                };

        FingerprintRemoveSidecar.Listener mRemovalListener =
                new FingerprintRemoveSidecar.Listener() {
                    public void onRemovalSucceeded(Fingerprint fingerprint) {
                        mHandler.obtainMessage(MSG_REFRESH_FINGERPRINT_TEMPLATES,
                                fingerprint.getBiometricId(), 0).sendToTarget();
                        updateDialog();
                    }

                    public void onRemovalError(Fingerprint fp, int errMsgId,
                            CharSequence errString) {
                        final Activity activity = getActivity();
                        if (activity != null) {
                            Toast.makeText(activity, errString, Toast.LENGTH_SHORT);
                        }
                        mHandler.obtainMessage(MSG_RELOAD_FINGERPRINT_TEMPLATES)
                                .sendToTarget();
                        updateDialog();
                    }

                    private void updateDialog() {
                        RenameDialog renameDialog = (RenameDialog) getFragmentManager().
                                findFragmentByTag(RenameDialog.class.getName());
                        if (renameDialog != null) {
                            renameDialog.enableDelete();
                        }
                    }
                };

        private final Handler mHandler = new Handler() {
            @Override
            public void handleMessage(android.os.Message msg) {
                switch (msg.what) {
                    case MSG_REFRESH_FINGERPRINT_TEMPLATES:
                        removeFingerprintPreference(msg.arg1);
                        updatePreferencesAfterFingerprintRemoved();
                        break;
                    case MSG_FINGER_AUTH_SUCCESS:
                        highlightFingerprintItem(msg.arg1);
                        retryFingerprint();
                        break;
                    case MSG_FINGER_AUTH_FAIL:
                        MSDLPlayerWrapper.INSTANCE.playToken(MSDLToken.FAILURE);
                        break;
                    case MSG_FINGER_AUTH_ERROR:
                        handleError(msg.arg1 /* errMsgId */, (CharSequence) msg.obj /* errStr */);
                        break;
                    case MSG_RELOAD_FINGERPRINT_TEMPLATES:
                        updatePreferencesAfterFingerprintRemoved();
                        break;
                    case MSG_FINGER_AUTH_HELP: {
                        // Not used
                        break;
                    }
                }
            }
        };

        /** Lambda function for creating a FingerprintExtPreferencesProvider::PreferenceInflater */
        @SuppressLint("RestrictedApi")
        private PreferenceScreen inflateFromResource(int resId) {
            return getPreferenceManager().inflateFromResource(
                    requireContext(),
                    resId,
                    /* rootPreferences */ null
            );
        }

        /**
         * Lambda function for handling click event in preferences from
         * FingerprintExtPreferencesProvider
         */
        private boolean onExtIntentPreferenceClick(@NonNull Preference preference) {
            if (!(preference instanceof PrimarySwitchIntentPreference) || mToken == null) {
                return false;
            }

            mLaunchedExtPrefKey = preference.getKey();
            startActivityForResult(
                    ((PrimarySwitchIntentPreference) preference).getLaunchedIntent(mToken),
                    LAUNCH_EXT_PREF_REQUEST
            );
            return true;
        }

        /**
         * Add new preferences from FingerprintExtPreferencesProvider
         */
        public void setupExtFingerprintPreferences() {
            FingerprintExtPreferencesProvider preferencesProvider = getExtPreferenceProvider(
                    requireContext());
            for (int index = 0; index < preferencesProvider.getSize(); ++index) {
                final RestrictedPreference preference = preferencesProvider.newPreference(
                        index, this::inflateFromResource);
                if (preference == null || findPreference(preference.getKey()) != null) {
                    continue;
                }
                if (preference instanceof PrimarySwitchIntentPreference intentPref) {
                    intentPref.setOnPreferenceClickListener(this::onExtIntentPreferenceClick);

                    String resultKey = intentPref.getConfirmDialogFragmentResultKey();
                    if (!TextUtils.isEmpty(resultKey)) {
                        getChildFragmentManager().setFragmentResultListener(resultKey, this,
                                (requestKey, result) ->
                                        intentPref.processConfirmationDialogResult(result));
                        intentPref.setOnPreferenceChangeListener((pref, newValue) -> {
                            PrimarySwitchIntentPreference.ConfirmationDialogDetails details =
                                    intentPref.getConfirmationDialogBeforeStateChange(newValue);
                            if (details != null) {
                                details.getFragment().show(getChildFragmentManager(),
                                        details.getTag());
                                return false;
                            } else {
                                // Change it directly
                                return true;
                            }
                        });
                    }
                }
                mExtPrefKeys.add(preference.getKey());
                mFingerprintUnlockCategory.addPreference(preference);
            }
        }

        @NonNull
        public static FingerprintExtPreferencesProvider getExtPreferenceProvider(
                @NonNull Context context) {
            return FeatureFactory.getFeatureFactory().getFingerprintFeatureProvider()
                    .getExtPreferenceProvider(context);
        }

        @Nullable
        static BiometricsLogger getBiometricsLogger() {
            return FeatureFactory.getFeatureFactory()
                    .getBiometricsFeatureProvider().getBiometricsLogger();
        }

        /**
         *
         */
        protected void handleError(int errMsgId, CharSequence msg) {
            switch (errMsgId) {
                case FingerprintManager.FINGERPRINT_ERROR_CANCELED:
                case FingerprintManager.FINGERPRINT_ERROR_USER_CANCELED:
                    // Only happens if we get preempted by another activity, or canceled by the
                    // user (e.g. swipe up to home). Ignored.
                    return;
                case FingerprintManager.FINGERPRINT_ERROR_LOCKOUT:
                    mInFingerprintLockout = true;
                    // We've been locked out.  Reset after 30s.
                    if (!mHandler.hasCallbacks(mFingerprintLockoutReset)) {
                        mHandler.postDelayed(mFingerprintLockoutReset,
                                LOCKOUT_DURATION);
                    }
                    break;
                case FingerprintManager.FINGERPRINT_ERROR_LOCKOUT_PERMANENT:
                    mInFingerprintLockout = true;
                    break;
            }

            if (mInFingerprintLockout) {
                // Activity can be null on a screen rotation.
                final Activity activity = getActivity();
                if (activity != null) {
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show();
                }
            }
            retryFingerprint(); // start again
        }

        private void retryFingerprint() {
            if (isUdfps()) {
                // Do not authenticate for UDFPS devices.
                return;
            }

            if (mRemovalSidecar.inProgress()
                    || 0 == mFingerprintManager.getEnrolledFingerprints(mUserId).size()) {
                return;
            }
            // Don't start authentication if ChooseLockGeneric is showing, otherwise if the user
            // is in FP lockout, a toast will show on top
            if (mLaunchedConfirm) {
                return;
            }
            if (!mInFingerprintLockout) {
                mAuthenticateSidecar.startAuthentication(mUserId);
                mAuthenticateSidecar.setListener(mAuthenticateListener);
            }
        }

        @Override
        public int getMetricsCategory() {
            return SettingsEnums.FINGERPRINT;
        }

        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            mIsExpressiveThemeStyle = SettingsThemeHelper.isExpressiveTheme(getPrefContext());

            Activity activity = getActivity();
            mFingerprintManager = Utils.getFingerprintManagerOrNull(activity);
            mFingerprintUpdater = new FingerprintUpdater(activity, mFingerprintManager);
            mSensorProperties = mFingerprintManager.getSensorPropertiesInternal();

            mToken = getIntent().getByteArrayExtra(
                    ChooseLockSettingsHelper.EXTRA_KEY_CHALLENGE_TOKEN);
            mChallenge = activity.getIntent()
                    .getLongExtra(BiometricEnrollBase.EXTRA_KEY_CHALLENGE, -1L);

            mAuthenticateSidecar = (FingerprintAuthenticateSidecar)
                    getFragmentManager().findFragmentByTag(TAG_AUTHENTICATE_SIDECAR);
            if (mAuthenticateSidecar == null) {
                mAuthenticateSidecar = new FingerprintAuthenticateSidecar();
                getFragmentManager().beginTransaction()
                        .add(mAuthenticateSidecar, TAG_AUTHENTICATE_SIDECAR).commit();
            }
            mAuthenticateSidecar.setFingerprintManager(mFingerprintManager);

            mRemovalSidecar = (FingerprintRemoveSidecar)
                    getFragmentManager().findFragmentByTag(TAG_REMOVAL_SIDECAR);
            if (mRemovalSidecar == null) {
                mRemovalSidecar = new FingerprintRemoveSidecar();
                getFragmentManager().beginTransaction()
                        .add(mRemovalSidecar, TAG_REMOVAL_SIDECAR).commit();
            }
            mRemovalSidecar.setFingerprintUpdater(mFingerprintUpdater);
            mRemovalSidecar.setListener(mRemovalListener);

            RenameDialog renameDialog = (RenameDialog) getFragmentManager().
                    findFragmentByTag(RenameDialog.class.getName());
            if (renameDialog != null) {
                renameDialog.setDeleteInProgress(mRemovalSidecar.inProgress());
            }

            mFingerprintsRenaming = new HashMap<Integer, String>();
            mUserId = getActivity().getIntent().getIntExtra(
                    Intent.EXTRA_USER_ID, UserHandle.myUserId());
            mHasFirstEnrolled = mFingerprintManager.hasEnrolledFingerprints(mUserId);

            if (savedInstanceState != null) {
                mFingerprintsRenaming = (HashMap<Integer, String>)
                        savedInstanceState.getSerializable("mFingerprintsRenaming");
                mToken = savedInstanceState.getByteArray(
                        ChooseLockSettingsHelper.EXTRA_KEY_CHALLENGE_TOKEN);
                mLaunchedConfirm = savedInstanceState.getBoolean(
                        KEY_LAUNCHED_CONFIRM, false);
                mIsEnrolling = savedInstanceState.getBoolean(KEY_IS_ENROLLING, mIsEnrolling);
                mLaunchedExtPrefKey = savedInstanceState.getString(
                        KEY_IS_LAUNCHING_EXT_PREF, mLaunchedExtPrefKey);
                mHasRunChallengeInvoker = savedInstanceState.getBoolean(
                        KEY_HAS_RUN_CHALLENGE_INVOKER, /* defaultValue= */ false);
                mHasFirstEnrolled = savedInstanceState.getBoolean(KEY_HAS_FIRST_ENROLLED,
                        mHasFirstEnrolled);
                mBiometricsAuthenticationRequested = savedInstanceState.getBoolean(
                        KEY_BIOMETRICS_AUTHENTICATION_REQUESTED);
                mGkPwHandle = savedInstanceState.getLong(KEY_GK_PW_HANDLE);
                mDelayRetryFingerprintForLockoutReset = savedInstanceState.getBoolean(
                        KEY_DELAY_RETRY_FINGERPRINT_FOR_LOCKOUT_RESET, false);
            }

            // (mLaunchedConfirm or mIsEnrolling) means that we are waiting an activity result.
            if (!mLaunchedConfirm && !mIsEnrolling) {
                // Need to authenticate a session token if none
                if (mToken == null) {
                    mLaunchedConfirm = true;
                    launchChooseOrConfirmLock();
                } else if (!mHasFirstEnrolled) {
                    mIsEnrolling = true;
                    addFirstFingerprint(null);
                }
            }
            final PreferenceScreen root = getPreferenceScreen();
            root.removeAll();
            addPreferencesFromResource(getPreferenceScreenResId());
            updateFooterColumns(activity);
        }

        private void updateFooterColumns(@NonNull Activity activity) {
            boolean isFingerprintDisabledByAdmin;
            if (android.app.admin.flags.Flags.policyTransparencyRefactorEnabled()
                    && android.app.admin.flags.Flags.setKeyguardDisabledFeaturesCoexistence()) {
                PolicyEnforcementInfo info =
                        RestrictedLockUtilsInternal.getEnforcingAdminsForKeyguardFeatures(activity,
                                DevicePolicyManager.KEYGUARD_DISABLE_FINGERPRINT, mUserId);
                isFingerprintDisabledByAdmin =
                        info != null && info.getMostImportantEnforcingAdmin() != null;
            } else {
                isFingerprintDisabledByAdmin =
                        RestrictedLockUtilsInternal.checkIfKeyguardFeaturesDisabled(activity,
                                DevicePolicyManager.KEYGUARD_DISABLE_FINGERPRINT, mUserId) != null;
            }

            final Intent helpIntent;
            final View.OnClickListener learnMoreClickListener;
            if (getHelpResource() != 0) {
                helpIntent = HelpUtils.getHelpIntent(
                        activity, getString(getHelpResource()), activity.getClass().getName());
                learnMoreClickListener = (v) -> {
                    activity.startActivityForResult(helpIntent, 0);
                };
            } else {
                helpIntent = null;
                learnMoreClickListener = null;
            }

            mFooterColumns.clear();
            if (isFingerprintDisabledByAdmin) {
                final DevicePolicyManager devicePolicyManager =
                        getSystemService(DevicePolicyManager.class);
                final FooterColumn column1 = new FooterColumn();
                column1.mTitle = devicePolicyManager.getResources().getString(
                        FINGERPRINT_UNLOCK_DISABLED_EXPLANATION,
                        () -> getString(
                                R.string.security_fingerprint_disclaimer_lockscreen_disabled_1
                        )
                );

                if (android.app.admin.flags.Flags.policyTransparencyRefactorEnabled()
                        && android.app.admin.flags.Flags.setKeyguardDisabledFeaturesCoexistence()) {
                    PolicyEnforcementInfo info =
                            RestrictedLockUtilsInternal.getEnforcingAdminsForKeyguardFeatures(
                                    activity, DevicePolicyManager.KEYGUARD_DISABLE_FINGERPRINT,
                                    mUserId);
                    column1.mLearnMoreClickListener =
                            (v) -> RestrictedLockUtils.sendShowAdminSupportDetailsIntent(activity,
                                    info.getMostImportantEnforcingAdmin(),
                                    KEYGUARD_DISABLED_FEATURES_POLICY);
                } else {
                    column1.mLearnMoreClickListener =
                            (v) -> RestrictedLockUtils.sendShowAdminSupportDetailsIntent(activity,
                                    RestrictedLockUtilsInternal.checkIfKeyguardFeaturesDisabled(
                                            activity,
                                            DevicePolicyManager.KEYGUARD_DISABLE_FINGERPRINT,
                                            mUserId));
                }

                column1.mLearnMoreOverrideText = getText(R.string.admin_support_more_info);
                mFooterColumns.add(column1);

                final FooterColumn column2 = new FooterColumn();
                column2.mTitle = getText(
                        R.string.security_fingerprint_disclaimer_lockscreen_disabled_2
                );
                if (helpIntent != null) {
                    if (!isUdfps() && isScreenOffUnlcokSupported()) {
                        column2.mLearnMoreOverrideText = getText(
                                R.string.security_settings_fingerprint_settings_footer_learn_more);
                    }
                    column2.mLearnMoreClickListener = learnMoreClickListener;
                }
                mFooterColumns.add(column2);
            } else {
                final FooterColumn column = new FooterColumn();
                final FingerprintSettingsFeatureProvider featureProvider =
                        FeatureFactory.getFeatureFactory().getFingerprintFeatureProvider()
                                .getFingerprintSettingsFeatureProvider();
                column.mTitle = getString(isPrivateProfile()
                        ? R.string.private_space_fingerprint_enroll_introduction_message
                        : R.string.security_settings_fingerprint_enroll_introduction_v3_message,
                        DeviceHelper.getDeviceName(getActivity()));
                if (helpIntent != null) {
                    column.mLearnMoreClickListener = learnMoreClickListener;
                    column.mLearnMoreOverrideText = getText(
                            featureProvider.getSettingPageFooterLearnMoreDescription());
                }
                mFooterColumns.add(column);
            }
        }

        private boolean isUdfps() {
            mFingerprintManager = Utils.getFingerprintManagerOrNull(getActivity());
            if (mFingerprintManager != null) {
                mSensorProperties = mFingerprintManager.getSensorPropertiesInternal();
                for (FingerprintSensorPropertiesInternal prop : mSensorProperties) {
                    if (prop.isAnyUdfpsType()) {
                        return true;
                    }
                }
            }
            return false;
        }

        private boolean isSfps() {
            mFingerprintManager = Utils.getFingerprintManagerOrNull(getActivity());
            if (mFingerprintManager != null) {
                mSensorProperties = mFingerprintManager.getSensorPropertiesInternal();
                for (FingerprintSensorPropertiesInternal prop : mSensorProperties) {
                    if (prop.isAnySidefpsType()) {
                        return true;
                    }
                }
            }
            return false;
        }

        private boolean isScreenOffUnlcokSupported() {
            if (isUdfps()) {
                return getContext().getResources().getBoolean(
                        com.android.internal.R.bool.config_screen_off_udfps_enabled);
            } else if (!isUdfps()) {
                return getContext().getResources().getBoolean(
                        org.lineageos.platform.internal.R.bool.config_fingerprintWakeAndUnlock);
            }
            return false;
        }

        protected void removeFingerprintPreference(int fingerprintId) {
            String name = genKey(fingerprintId);
            Log.e(TAG, "removeFingerprintPreference : " + fingerprintId);
            Preference prefToRemove = findPreference(name);
            if (prefToRemove != null) {
                if (!getPreferenceScreen().removePreference(prefToRemove)) {
                    Log.w(TAG, "Failed to remove preference with key " + name);
                }
            } else {
                Log.w(TAG, "Can't find preference to remove: " + name);
            }
        }

        /**
         * Important!
         *
         * Don't forget to update the SecuritySearchIndexProvider if you are doing any change in the
         * logic or adding/removing preferences here.
         */
        private PreferenceScreen createPreferenceHierarchy() {
            PreferenceScreen root = getPreferenceScreen();
            addFingerprintPreferences(root);
            if (Flags.biometricsOnboardingEducation()) {
                setupUseFingerprintToPreferences();
            }
            setPreferenceScreen(root);
            return root;
        }

        private void addFingerprintPreferences(PreferenceGroup root) {
            final String fpPrefKey = addFingerprintItemPreferences(root);
            for (AbstractPreferenceController controller : mControllers) {
                if (controller instanceof FingerprintSettingsPreferenceController) {
                    ((FingerprintSettingsPreferenceController) controller).setUserId(mUserId);
                } else if (controller instanceof FingerprintUnlockCategoryController) {
                    ((FingerprintUnlockCategoryController) controller).setUserId(mUserId);
                }
            }

            // This needs to be after setting ids, otherwise
            // |mRequireScreenOnToAuthPreferenceController.isChecked| is always checking the primary
            // user instead of the user with |mUserId|.
            if ((!isUdfps() && isScreenOffUnlcokSupported())
                    || (screenOffUnlockUdfps() && isScreenOffUnlcokSupported())
                    || getExtPreferenceProvider(requireContext()).getSize() > 0) {
                addFingerprintUnlockCategory();
            }
            final int descriptionRes = FeatureFactory.getFeatureFactory()
                    .getFingerprintFeatureProvider().getFingerprintSettingsFeatureProvider()
                    .getSettingPageDescription();
            if (ResourceId.isValid(descriptionRes)) {
                final Preference preference = findPreference(KEY_FINGERPRINT_DESCRIPTION);
                preference.setTitle(descriptionRes);
                preference.setVisible(true);
            }
            createFooterPreference(root);
        }

        private String addFingerprintItemPreferences(PreferenceGroup root) {
            mFingerprintsEnrolledCategory = findPreference(KEY_FINGERPRINTS_ENROLLED_CATEGORY);
            if (mFingerprintsEnrolledCategory != null) {
                mFingerprintsEnrolledCategory.removeAll();
            }
            if (Flags.biometricsOnboardingEducation()) {
                mFingerprintsEnrolledCategory.setTitle(root.getContext().getString(
                        R.string.security_settings_fingerprint_title));
            }

            String keyToReturn = getAddFingerprintPreferenceKey();
            final List<Fingerprint> items = mFingerprintManager.getEnrolledFingerprints(mUserId);
            final int fingerprintCount = items.size();
            for (int i = 0; i < fingerprintCount; i++) {
                final Fingerprint item = items.get(i);
                FingerprintPreference pref = new FingerprintPreference(root.getContext(),
                        this /* onDeleteClickListener */);
                String key = genKey(item.getBiometricId());
                if (i == 0) {
                    keyToReturn = key;
                }
                pref.setKey(key);
                pref.setTitle(item.getName());
                pref.setFingerprint(item);
                pref.setPersistent(false);
                pref.setIcon(R.drawable.ic_fingerprint_24dp);
                if (mRemovalSidecar.isRemovingFingerprint(item.getBiometricId())) {
                    pref.setEnabled(false);
                }
                if (mFingerprintsRenaming.containsKey(item.getBiometricId())) {
                    pref.setTitle(mFingerprintsRenaming.get(item.getBiometricId()));
                }
                mFingerprintsEnrolledCategory.addPreference(pref);
                pref.setOnPreferenceChangeListener(this);
            }
            if (Flags.biometricsOnboardingEducation() && isUdfps() && fingerprintCount > 0) {
                // Setup check enrolled fingerprints preference
                Preference pref = new Preference(root.getContext());
                pref.setKey(KEY_FINGERPRINT_CHECK_ENROLLED);
                pref.setTitle(root.getContext().getString(
                        R.string.fingerprint_check_enrolled_title));
                pref.setIcon(R.drawable.ic_check_list_24dp);
                pref.setVisible(true);
                mFingerprintsEnrolledCategory.addPreference(pref);
                pref.setOnPreferenceChangeListener(this);
            }
            mAddFingerprintPreference = findPreference(getAddFingerprintPreferenceKey());
            setupAddFingerprintPreference();
            return keyToReturn;
        }

        private void setupAddFingerprintPreference() {
            mAddFingerprintPreference.setOnPreferenceChangeListener(this);
            if (mIsExpressiveThemeStyle
                    && (mAddFingerprintPreference instanceof ButtonPreference)) {
                ((ButtonPreference) mAddFingerprintPreference).setOnClickListener(view -> {
                    mIsEnrolling = true;
                    Intent intent = new Intent();
                    intent.setClassName(SETTINGS_PACKAGE_NAME,
                            FingerprintEnroll.AddAdditionalFingerprint.class.getName());
                    intent.putExtra(Intent.EXTRA_USER_ID, mUserId);
                    intent.putExtra(ChooseLockSettingsHelper.EXTRA_KEY_CHALLENGE_TOKEN, mToken);
                    if (mCalibrator != null) {
                        intent.putExtras(mCalibrator.getExtrasForNextIntent());
                    }
                    startActivityForResult(intent, ADD_FINGERPRINT_REQUEST);
                });
            }

            updateAddPreference();
        }

        /**
         * Lambda function for setCategoryHasChildrenSupplier
         */
        private boolean fingerprintUnlockCategoryHasVisibleChild() {
            if (!mExtPrefKeys.isEmpty()) return true;
            boolean hasVisibleChild = false;
            for (int i = 0; i < mFingerprintUnlockCategory.getPreferenceCount(); i++) {
                if (mFingerprintUnlockCategory.getPreference(i).isVisible()) {
                    hasVisibleChild = true;
                    break;
                }
            }
            return hasVisibleChild;
        }

        private void addFingerprintUnlockCategory() {
            mFingerprintUnlockCategory = findPreference(KEY_FINGERPRINT_UNLOCK_CATEGORY);
            if (mFingerprintUnlockCategoryPreferenceController != null) {
                mFingerprintUnlockCategoryPreferenceController.setCategoryHasChildrenSupplier(
                        this::fingerprintUnlockCategoryHasVisibleChild);
            }

            if (!isUdfps() && isScreenOffUnlcokSupported()) {
                setupFingerprintUnlockCategoryPreferencesForScreenOnToAuth();
            } else if (screenOffUnlockUdfps() && isScreenOffUnlcokSupported()) {
                setupFingerprintUnlockCategoryPreferencesForScreenOffUnlock();
            }
            setupExtFingerprintPreferences();
            if (mFingerprintUnlockCategoryPreferenceController != null) {
                updateFingerprintUnlockCategoryVisibility();
            }
        }

        private void updateFingerprintUnlockCategoryVisibility() {
            if (mRequireScreenOnToAuthPreferenceController != null) {
                final int status =
                        mRequireScreenOnToAuthPreferenceController.getAvailabilityStatus();
                updatePreferenceVisibility(status, mRequireScreenOnToAuthPreference);
            }
            if (mScreenOffUnlockUdfpsPreferenceController != null) {
                final int status =
                        mScreenOffUnlockUdfpsPreferenceController.getAvailabilityStatus();
                updatePreferenceVisibility(status, mScreenOffUnlockUdfpsPreference);
            }

            final int categoryStatus =
                    mFingerprintUnlockCategoryPreferenceController.getAvailabilityStatus();
            updatePreferenceVisibility(categoryStatus, mFingerprintUnlockCategory);

            if (!mExtPrefKeys.isEmpty()) {
                for (String key: mExtPrefKeys) {
                    Preference preference = mFingerprintUnlockCategory.findPreference(key);
                    if (preference != null) {
                        updatePreferenceVisibility(categoryStatus, preference);
                    }
                }
            }
        }

        private void updatePreferenceVisibility(int availabilityStatus, Preference preference) {
            if (availabilityStatus == AVAILABLE) {
                preference.setVisible(true);
                preference.setEnabled(true);
            } else if (availabilityStatus == CONDITIONALLY_UNAVAILABLE) {
                preference.setVisible(true);
                preference.setEnabled(false);
            } else {
                preference.setVisible(false);
            }
        }

        private void setupFingerprintUnlockCategoryPreferencesForScreenOnToAuth() {
            mRequireScreenOnToAuthPreference = findPreference(KEY_REQUIRE_SCREEN_ON_TO_AUTH);
            mRequireScreenOnToAuthPreference.setChecked(
                    mRequireScreenOnToAuthPreferenceController.isChecked());
            mRequireScreenOnToAuthPreference.setOnPreferenceChangeListener(
                    (preference, newValue) -> {
                        final boolean isChecked = ((TwoStatePreference) preference).isChecked();
                        mRequireScreenOnToAuthPreferenceController.setChecked(!isChecked);
                        return true;
                    });
        }

        private void setupFingerprintUnlockCategoryPreferencesForScreenOffUnlock() {
            mScreenOffUnlockUdfpsPreference = findPreference(KEY_SCREEN_OFF_FINGERPRINT_UNLOCK);
            mScreenOffUnlockUdfpsPreference.setChecked(
                    mScreenOffUnlockUdfpsPreferenceController.isChecked());
            mScreenOffUnlockUdfpsPreference.setOnPreferenceChangeListener(
                    (preference, newValue) -> {
                        final boolean isChecked = ((TwoStatePreference) preference).isChecked();
                        mScreenOffUnlockUdfpsPreferenceController.setChecked(!isChecked);
                        return true;
                    });
        }

        private void setupUseFingerprintToPreferences() {
            final PreferenceCategory category =
                    findPreference(KEY_BIOMETRICS_USE_FINGERPRINT_TO_CATEGORY);
            category.setVisible(true);
            // Setup use fingerprint to unlock preference
            final FingerprintSettingsKeyguardUnlockPreferenceController fpUnlockController =
                    use(FingerprintSettingsKeyguardUnlockPreferenceController.class);
            fpUnlockController.setUserId(mUserId);
            fpUnlockController.displayPreference(getPreferenceScreen());
            findPreference(fpUnlockController.getPreferenceKey())
                    .setOnPreferenceChangeListener(fpUnlockController);

            // Setup use fingerprint to verify it's you in apps preference
            final FingerprintSettingsAppsPreferenceController fingerprintAppController =
                    use(FingerprintSettingsAppsPreferenceController.class);
            fingerprintAppController.setUserId(mUserId);
            fingerprintAppController.displayPreference(getPreferenceScreen());
            findPreference(fingerprintAppController.getPreferenceKey())
                    .setOnPreferenceChangeListener(fingerprintAppController);
        }

        private void updateUseFingerprintToEnableStatus() {
            final PreferenceCategory category =
                    findPreference(KEY_BIOMETRICS_USE_FINGERPRINT_TO_CATEGORY);
            if (!category.isVisible()) {
                return;
            }
            final boolean hasFingerprintEnrolled =
                    mFingerprintManager.getEnrolledFingerprints(mUserId).size() > 0;

            final FingerprintSettingsKeyguardUnlockPreferenceController fpUnlockController =
                    use(FingerprintSettingsKeyguardUnlockPreferenceController.class);
            findPreference(fpUnlockController.getPreferenceKey())
                    .setEnabled(hasFingerprintEnrolled);

            final FingerprintSettingsAppsPreferenceController fingerprintAppController =
                    use(FingerprintSettingsAppsPreferenceController.class);
            findPreference(fingerprintAppController.getPreferenceKey())
                    .setEnabled(hasFingerprintEnrolled);
        }

        private void updatePreferencesAfterFingerprintRemoved() {
            updateAddPreference();
            updateUseFingerprintToEnableStatus();
            if ((!isUdfps() && isScreenOffUnlcokSupported()) ||
                    (screenOffUnlockUdfps() && isScreenOffUnlcokSupported())) {
                updateFingerprintUnlockCategoryVisibility();
            }
            updatePreferences();
        }

        private void updateAddPreference() {
            if (getActivity() == null) {
                return; // Activity went away
            }

            mAddFingerprintPreference = findPreference(getAddFingerprintPreferenceKey());

            if (mAddFingerprintPreference == null) {
                return; // b/275519315 Skip if updateAddPreference() invoke before addPreference()
            }

            updateAddingButtonStyle();

            /* Disable preference if too many fingerprints added */
            final int max = getContext().getResources().getInteger(
                    com.android.internal.R.integer.config_fingerprintMaxTemplatesPerUser);
            boolean tooMany = mFingerprintManager.getEnrolledFingerprints(mUserId).size() >= max;
            // retryFingerprint() will be called when remove finishes
            // need to disable enroll or have a way to determine if enroll is in progress
            final boolean removalInProgress = mRemovalSidecar.inProgress();
            boolean iAdminBlockingAuth;
            if (android.app.admin.flags.Flags.policyTransparencyRefactorEnabled()
                    && android.app.admin.flags.Flags.setKeyguardDisabledFeaturesCoexistence()) {
                final PolicyEnforcementInfo policyInfo =
                        RestrictedLockUtilsInternal.getEnforcingAdminsForKeyguardFeatures(
                                getContext(), DevicePolicyManager.KEYGUARD_DISABLE_FINGERPRINT,
                                mUserId);
                iAdminBlockingAuth =
                        (policyInfo != null && policyInfo.getMostImportantEnforcingAdmin() != null);
            } else {
                iAdminBlockingAuth =
                        RestrictedLockUtilsInternal.checkIfKeyguardFeaturesDisabled(
                                getContext(), DevicePolicyManager.KEYGUARD_DISABLE_FINGERPRINT,
                                mUserId) != null;
            }

            CharSequence maxSummary = tooMany ?
                    getContext().getString(R.string.fingerprint_add_max, max) : "";
            mAddFingerprintPreference.setSummary(maxSummary);
            mAddFingerprintPreference.setEnabled(!iAdminBlockingAuth
                    && !tooMany && !removalInProgress && mToken != null);
        }

        private void updateAddingButtonStyle() {
            final Preference nonExpressiveBtnPreference = findPreference(KEY_FINGERPRINT_ADD);
            final ButtonPreference expressiveBtnPreference =
                    findPreference(KEY_FINGERPRINT_ADD_EXPRESSIVE);

            if (nonExpressiveBtnPreference != null) {
                nonExpressiveBtnPreference.setVisible(!shouldShowExpressiveAddFingerprintPref());
            }

            if (expressiveBtnPreference != null) {
                expressiveBtnPreference.setVisible(shouldShowExpressiveAddFingerprintPref());
            }
        }

        private void createFooterPreference(PreferenceGroup root) {
            final Context context = getActivity();
            if (context == null) {
                return;
            }
            mFingerprintUnlockFooter = findPreference(KEY_FINGERPRINT_UNLOCK_FOOTER);
            if (mFingerprintUnlockFooter != null) {
                mFingerprintUnlockFooter.removeAll();
            }
            for (int i = 0; i < mFooterColumns.size(); ++i) {
                final FooterColumn column = mFooterColumns.get(i);
                final FooterPreference footer = new FooterPreference.Builder(context)
                        .setTitle(column.mTitle).build();
                if (i > 0) {
                    footer.setIconVisibility(View.GONE);
                }
                if (column.mLearnMoreClickListener != null) {
                    footer.setLearnMoreAction(column.mLearnMoreClickListener);
                    if (!TextUtils.isEmpty(column.mLearnMoreOverrideText)) {
                        footer.setLearnMoreText(column.mLearnMoreOverrideText);
                    }
                }
                mFingerprintUnlockFooter.addPreference(footer);
            }
        }

        private static String genKey(int id) {
            return KEY_FINGERPRINT_ITEM_PREFIX + "_" + id;
        }

        @Override
        public void onResume() {
            super.onResume();
            mInFingerprintLockout = false;
            // Make sure we reload the preference hierarchy since fingerprints may be added,
            // deleted or renamed.
            updatePreferences();
            if (mRemovalSidecar != null) {
                mRemovalSidecar.setListener(mRemovalListener);
            }

            if (!mLaunchedConfirm && !mIsEnrolling) {
                mCalibrator = FeatureFactory.getFeatureFactory().getFingerprintFeatureProvider()
                        .getUdfpsEnrollCalibrator(getActivity().getApplicationContext(), null,
                                null);
            }
        }

        private void updatePreferences() {
            createPreferenceHierarchy();
            if (mDelayRetryFingerprintForLockoutReset) {
                mDelayRetryFingerprintForLockoutReset = false;
                // Delay starting fingerprint authentication to avoid a race condition where it's
                // canceled by system's lockout reset (triggered by primary auth confirmation).
                mHandler.postDelayed(mRetryFingerprintRunnable,
                        RETRY_FINGERPRINT_DELAY_FOR_LOCKOUT_RESET_MS);
            } else if (!mHandler.hasCallbacks(mRetryFingerprintRunnable)) {
                retryFingerprint();
            }
        }

        @Override
        public void onPause() {
            super.onPause();
            mHandler.removeCallbacks(mRetryFingerprintRunnable);
            if (mRemovalSidecar != null) {
                mRemovalSidecar.setListener(null);
            }
            if (mAuthenticateSidecar != null) {
                mAuthenticateSidecar.setListener(null);
                mAuthenticateSidecar.stopAuthentication();
                mHandler.removeCallbacks(mFingerprintLockoutReset);
            }
        }

        @Override
        public void onStop() {
            super.onStop();
            if (!getActivity().isChangingConfigurations() && !mLaunchedConfirm && !mIsEnrolling
                    && mLaunchedExtPrefKey.isEmpty()) {
                Log.d(TAG, "Finish activity for unknown stop");
                setResult(RESULT_TIMEOUT);
                getActivity().finish();
            }
        }

        @Override
        protected int getPreferenceScreenResId() {
            return R.xml.security_settings_fingerprint;
        }

        @Override
        protected String getLogTag() {
            return TAG;
        }

        @Override
        public void onSaveInstanceState(final Bundle outState) {
            outState.putByteArray(ChooseLockSettingsHelper.EXTRA_KEY_CHALLENGE_TOKEN,
                    mToken);
            outState.putBoolean(KEY_LAUNCHED_CONFIRM, mLaunchedConfirm);
            outState.putBoolean(KEY_DELAY_RETRY_FINGERPRINT_FOR_LOCKOUT_RESET,
                    mDelayRetryFingerprintForLockoutReset);
            outState.putSerializable("mFingerprintsRenaming", mFingerprintsRenaming);
            outState.putBoolean(KEY_IS_ENROLLING, mIsEnrolling);
            outState.putString(KEY_IS_LAUNCHING_EXT_PREF, mLaunchedExtPrefKey);
            outState.putBoolean(KEY_HAS_FIRST_ENROLLED, mHasFirstEnrolled);
            outState.putBoolean(KEY_HAS_RUN_CHALLENGE_INVOKER, mHasRunChallengeInvoker);
            outState.putBoolean(KEY_BIOMETRICS_AUTHENTICATION_REQUESTED,
                    mBiometricsAuthenticationRequested);
            outState.putLong(KEY_GK_PW_HANDLE, mGkPwHandle);
        }

        @Override
        public boolean onPreferenceTreeClick(Preference pref) {
            final String key = pref.getKey();
            if (KEY_FINGERPRINT_ADD.equals(key)) {
                mIsEnrolling = true;
                Intent intent = new Intent();
                intent.setClassName(SETTINGS_PACKAGE_NAME,
                        FingerprintEnroll.AddAdditionalFingerprint.class.getName());
                intent.putExtra(Intent.EXTRA_USER_ID, mUserId);
                intent.putExtra(ChooseLockSettingsHelper.EXTRA_KEY_CHALLENGE_TOKEN, mToken);
                if (mCalibrator != null) {
                    intent.putExtras(mCalibrator.getExtrasForNextIntent());
                }
                startActivityForResult(intent, ADD_FINGERPRINT_REQUEST);
            } else if (pref instanceof FingerprintPreference) {
                FingerprintPreference fpref = (FingerprintPreference) pref;
                final Fingerprint fp = fpref.getFingerprint();
                showRenameDialog(fp);
            } else if (KEY_FINGERPRINT_CHECK_ENROLLED.equals(key)) {
                showCheckEnrolledDialog();
            }
            return super.onPreferenceTreeClick(pref);
        }

        @Override
        public void onDeleteClick(FingerprintPreference p) {
            final boolean hasMultipleFingerprint =
                    mFingerprintManager.getEnrolledFingerprints(mUserId).size() > 1;
            final Fingerprint fp = p.getFingerprint();

            if (hasMultipleFingerprint) {
                if (mRemovalSidecar.inProgress()) {
                    Log.d(TAG, "Fingerprint delete in progress, skipping");
                    return;
                }
                DeleteFingerprintDialog.newInstance(fp, this /* target */)
                        .show(getFragmentManager(), DeleteFingerprintDialog.class.getName());
            } else {
                ConfirmLastDeleteDialog lastDeleteDialog = new ConfirmLastDeleteDialog();
                final boolean isProfileChallengeUser =
                        UserManager.get(getContext()).isManagedProfile(mUserId);
                final Bundle args = new Bundle();
                args.putParcelable("fingerprint", fp);
                args.putBoolean("isProfileChallengeUser", isProfileChallengeUser);
                lastDeleteDialog.setArguments(args);
                lastDeleteDialog.setTargetFragment(this, 0);
                lastDeleteDialog.show(getFragmentManager(),
                        ConfirmLastDeleteDialog.class.getName());
            }
        }

        private void showRenameDialog(final Fingerprint fp) {
            RenameDialog renameDialog = new RenameDialog();
            Bundle args = new Bundle();
            if (mFingerprintsRenaming.containsKey(fp.getBiometricId())) {
                final Fingerprint f = new Fingerprint(
                        mFingerprintsRenaming.get(fp.getBiometricId()),
                        fp.getGroupId(), fp.getBiometricId(), fp.getDeviceId());
                args.putParcelable("fingerprint", f);
            } else {
                args.putParcelable("fingerprint", fp);
            }
            renameDialog.setOnDismissListener((dialogInterface) -> {
                retryFingerprint();
            });
            renameDialog.setDeleteInProgress(mRemovalSidecar.inProgress());
            renameDialog.setArguments(args);
            renameDialog.setTargetFragment(this, 0);
            renameDialog.show(getFragmentManager(), RenameDialog.class.getName());
            mAuthenticateSidecar.stopAuthentication();
        }

        private void showCheckEnrolledDialog() {
            final CheckEnrolledDialog checkEnrolledDialog = new CheckEnrolledDialog();
            final Bundle args = new Bundle();
            args.putInt(CheckEnrolledDialog.KEY_USER_ID, mUserId);
            args.putParcelable(CheckEnrolledDialog.KEY_SENSOR_PROPERTIES, mSensorProperties.get(0));
            checkEnrolledDialog.setArguments(args);
            checkEnrolledDialog.setTargetFragment(this, 0);
            checkEnrolledDialog.show(getFragmentManager(), CheckEnrolledDialog.class.getName());
        }

        @Override
        public boolean onPreferenceChange(Preference preference, Object value) {
            boolean result = true;
            final String key = preference.getKey();
            if (KEY_FINGERPRINT_ENABLE_KEYGUARD_TOGGLE.equals(key)) {
                // TODO
            } else {
                Log.v(TAG, "Unknown key:" + key);
            }
            return result;
        }

        @Override
        public int getHelpResource() {
            return R.string.help_url_fingerprint;
        }

        @Override
        protected List<AbstractPreferenceController> createPreferenceControllers(Context context) {
            if (!isFingerprintHardwareDetected(context)) {
                Log.e(TAG, "Fingerprint hardware is not detected");
                mControllers = Collections.emptyList();
                return null;
            }

            mControllers = buildPreferenceControllers(context);
            return mControllers;
        }

        private List<AbstractPreferenceController> buildPreferenceControllers(Context context) {
            final List<AbstractPreferenceController> controllers =
                    createThePreferenceControllers(context);
            if (!isUdfps() && isScreenOffUnlcokSupported()) {
                for (AbstractPreferenceController controller : controllers) {
                    if (controller.getPreferenceKey() == KEY_FINGERPRINT_UNLOCK_CATEGORY) {
                        mFingerprintUnlockCategoryPreferenceController =
                                (FingerprintUnlockCategoryController) controller;
                    } else if (controller.getPreferenceKey() == KEY_REQUIRE_SCREEN_ON_TO_AUTH) {
                        mRequireScreenOnToAuthPreferenceController =
                                (FingerprintSettingsRequireScreenOnToAuthPreferenceController)
                                        controller;
                    }

                }
            } else if (screenOffUnlockUdfps() && isScreenOffUnlcokSupported()) {
                for (AbstractPreferenceController controller : controllers) {
                    if (controller.getPreferenceKey() == KEY_FINGERPRINT_UNLOCK_CATEGORY) {
                        mFingerprintUnlockCategoryPreferenceController =
                                (FingerprintUnlockCategoryController) controller;
                    } else if (controller.getPreferenceKey() == KEY_SCREEN_OFF_FINGERPRINT_UNLOCK) {
                        mScreenOffUnlockUdfpsPreferenceController =
                                (FingerprintSettingsScreenOffUnlockUdfpsPreferenceController)
                                        controller;
                    }

                }
            }

            if (mFingerprintUnlockCategoryPreferenceController == null
                    && getExtPreferenceProvider(requireContext()).getSize() > 0
                    && controllers != null) {
                for (AbstractPreferenceController controller : controllers) {
                    if (KEY_FINGERPRINT_UNLOCK_CATEGORY.equals(controller.getPreferenceKey())) {
                        mFingerprintUnlockCategoryPreferenceController =
                                (FingerprintUnlockCategoryController) controller;
                    }
                }
            }
            return controllers;
        }

        @Override
        public void onActivityResult(int requestCode, int resultCode, Intent data) {
            super.onActivityResult(requestCode, resultCode, data);
            if (requestCode == CONFIRM_REQUEST || requestCode == CHOOSE_LOCK_GENERIC_REQUEST) {
                mLaunchedConfirm = false;
                if (resultCode == RESULT_FINISHED || resultCode == RESULT_OK) {
                    mDelayRetryFingerprintForLockoutReset = true;
                    runChallengeGeneratedInvokers();
                    if (BiometricUtils.containsGatekeeperPasswordHandle(data)) {
                        mGkPwHandle = BiometricUtils.getGatekeeperPasswordHandle(data);
                        final Utils.BiometricStatus biometricAuthStatus =
                                Utils.requestBiometricAuthenticationForMandatoryBiometrics(
                                        getActivity(),
                                        mBiometricsAuthenticationRequested,
                                        mUserId);
                        if (biometricAuthStatus != Utils.BiometricStatus.NOT_ACTIVE) {
                            Utils.launchBiometricPromptForMandatoryBiometrics(this,
                                    BIOMETRIC_AUTH_REQUEST,
                                    mUserId, true /* hideBackground */);
                        } else {
                            handleAuthenticationSuccessful(mGkPwHandle);
                        }
                    } else {
                        Log.d(TAG, "Data null or GK PW missing");
                        finish();
                    }
                } else {
                    Log.d(TAG, "Password not confirmed");
                    finish();
                }
            } else if (requestCode == ADD_FINGERPRINT_REQUEST) {
                mIsEnrolling = false;
                if (resultCode == RESULT_TIMEOUT) {
                    Activity activity = getActivity();
                    activity.setResult(resultCode);
                    activity.finish();
                }
            } else if (requestCode == AUTO_ADD_FIRST_FINGERPRINT_REQUEST) {
                if (resultCode != RESULT_FINISHED) {
                    Log.d(TAG, "Add first fingerprint, fail or null data, result:" + resultCode);
                    if (resultCode == BiometricEnrollBase.RESULT_TIMEOUT) {
                        // If "Fingerprint Unlock" is closed because of timeout, notify result code
                        // back because "Face & Fingerprint Unlock" has to close itself for timeout
                        // case.
                        setResult(resultCode);
                    }
                    finish();
                    return;
                }

                if (mToken == null && data != null) {
                    mToken = data.getByteArrayExtra(
                            ChooseLockSettingsHelper.EXTRA_KEY_CHALLENGE_TOKEN);
                }
                if (mToken == null) {
                    Log.w(TAG, "Add first fingerprint, null token");
                    finish();
                    return;
                }

                if (mChallenge == -1L && data != null) {
                    mChallenge = data.getLongExtra(EXTRA_KEY_CHALLENGE, -1L);
                }
                if (mChallenge == -1L) {
                    Log.w(TAG, "Add first fingerprint, invalid challenge");
                    finish();
                    return;
                }

                mIsEnrolling = false;
                mHasFirstEnrolled = true;
                updateAddPreference();
            } else if (requestCode == BIOMETRIC_AUTH_REQUEST) {
                mBiometricsAuthenticationRequested = false;
                if (resultCode == RESULT_OK) {
                    if (mGkPwHandle == 0L) {
                        Log.e(TAG, "Gatekeeper password not set.");
                    } else {
                        handleAuthenticationSuccessful(mGkPwHandle);
                    }
                } else {
                    if (resultCode
                            == ConfirmDeviceCredentialActivity.BIOMETRIC_LOCKOUT_ERROR_RESULT) {
                        IdentityCheckBiometricErrorDialog
                                .showBiometricErrorDialogAndFinishActivityOnDismiss(getActivity(),
                                        Utils.BiometricStatus.LOCKOUT);
                    } else {
                        finish();
                    }
                }
            } else if (requestCode == LAUNCH_EXT_PREF_REQUEST) {
                if (resultCode == RESULT_TIMEOUT) {
                    Activity activity = getActivity();
                    if (activity != null) {
                        activity.setResult(resultCode);
                        activity.finish();
                        return;
                    }
                }

                if (!mLaunchedExtPrefKey.isEmpty()) {
                    final Preference preference = findPreference(mLaunchedExtPrefKey);
                    if (preference instanceof PrimarySwitchIntentPreference) {
                        ((PrimarySwitchIntentPreference) preference).forceUpdate();
                    }
                }
                mLaunchedExtPrefKey = "";
            }
        }

        private void runChallengeGeneratedInvokers() {
            if (mHasRunChallengeInvoker) {
                return;
            }
            mHasRunChallengeInvoker = true;

            List<ChallengeGeneratedInvoker> invokers = FeatureFactory.getFeatureFactory()
                    .getFingerprintFeatureProvider().getChallengeGeneratedInvokers();
            Log.d(TAG, "Num of ChallengeGeneratedInvoker: " + invokers.size());
            for (ChallengeGeneratedInvoker invoker: invokers) {
                Bundle bundle = getIntent().getBundleExtra(invoker.getIntentKeyForBundle());
                if (bundle == null) {
                    continue;
                }

                long startTime = System.currentTimeMillis();
                boolean result = invoker.invoke(this, bundle);
                Log.d(TAG, "Invoker for " + invoker.getIntentKeyForBundle() + " run "
                        + (System.currentTimeMillis() - startTime) + "ms, result: " + result);

                // We shall only have at most one invoker for each launching
                return;
            }
        }

        private void handleAuthenticationSuccessful(long gkPwHandle) {
            if (!mHasFirstEnrolled && !mIsEnrolling) {
                final Activity activity = getActivity();
                if (activity != null) {
                    // Apply pending transition for auto adding first fingerprint case
                    activity.overridePendingTransition(
                            com.google.android.setupdesign.R.anim.sud_slide_next_in,
                            com.google.android.setupdesign.R.anim.sud_slide_next_out);
                }

                // To have smoother animation, change flow to let next visible activity
                // to generateChallenge, then pass it back through activity result.
                // Token and challenge will be updated later through the activity result
                // of AUTO_ADD_FIRST_FINGERPRINT_REQUEST.
                mIsEnrolling = true;
                addFirstFingerprint(gkPwHandle);
            } else {
                mFingerprintManager.generateChallenge(mUserId,
                        (sensorId, userId, challenge) -> {
                            final Activity activity = getActivity();
                            if (activity == null || activity.isFinishing()) {
                                // Stop everything
                                Log.w(TAG, "activity detach or finishing");
                                return;
                            }

                            final GatekeeperPasswordProvider provider =
                                    new GatekeeperPasswordProvider(
                                            new LockPatternUtils(activity));
                            mToken = provider.requestGatekeeperHat(gkPwHandle, challenge,
                                    mUserId);
                            mChallenge = challenge;
                            provider.removeGatekeeperPasswordHandle(gkPwHandle);
                            updateAddPreference();
                        });
            }
        }

        @Override
        public void onDestroy() {
            super.onDestroy();
            if (getActivity().isFinishing()) {
                mFingerprintManager.revokeChallenge(mUserId, mChallenge);
            }
        }

        private Drawable getHighlightDrawable() {
            if (mHighlightDrawable == null) {
                final Activity activity = getActivity();
                if (activity != null) {
                    mHighlightDrawable = activity.getDrawable(R.drawable.preference_highlight);
                }
            }
            return mHighlightDrawable;
        }

        private void highlightFingerprintItem(int fpId) {
            MSDLPlayerWrapper.INSTANCE.playToken(MSDLToken.UNLOCK);
            String prefName = genKey(fpId);
            FingerprintPreference fpref = (FingerprintPreference) findPreference(prefName);
            if (fpref == null) {
                return;
            }
            clearAllFingerprintPreferenceHighlight();
            if (isUdfps()) {
                fpref.startHighlight();
            } else {
                fpref.startSfpsHighlight();
            }
            setupFingerprintRecognition(fpref, fpref.getFingerprint());
        }

        private void setupFingerprintRecognition(
                @NonNull FingerprintPreference fpref, Fingerprint fp) {
            final View view = fpref.getView();
            if (view == null) {
                return;
            }
            final AccessibilityManager a11y =
                    view.getContext().getSystemService(AccessibilityManager.class);
            if (a11y == null || !a11y.isTouchExplorationEnabled()) return;
            // Set content description that indicates which finger is recognized.
            view.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            view.setContentDescription(view.getContext().getString(
                    R.string.security_settings_fingerprint_recognition_description,
                    fp.getName()));
            view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public void onInitializeAccessibilityEvent(@NonNull View host,
                        @NonNull AccessibilityEvent event) {
                    if (event.getEventType() == TYPE_VIEW_ACCESSIBILITY_FOCUSED) {
                        // Clear the content description for fp recognition that a11y would speak
                        // the content description of title.
                        fpref.clearDescription();
                    }
                    super.onInitializeAccessibilityEvent(host, event);
                }
            });
        }

        private void clearAllFingerprintPreferenceHighlight() {
            if (mFingerprintsEnrolledCategory != null) {
                for (int i = 0; i < mFingerprintsEnrolledCategory.getPreferenceCount(); i++) {
                    Preference preference = mFingerprintsEnrolledCategory.getPreference(i);
                    if (preference instanceof FingerprintPreference) {
                        ((FingerprintPreference) preference).clearHighlight();
                    }
                }
            }
        }

        private void launchChooseOrConfirmLock() {
            final Intent intent = new Intent();
            final ChooseLockSettingsHelper.Builder builder =
                    new ChooseLockSettingsHelper.Builder(getActivity(), this);
            final boolean launched = builder.setRequestCode(CONFIRM_REQUEST)
                    .setTitle(getString(R.string.security_settings_fingerprint_preference_title))
                    .setRequestGatekeeperPasswordHandle(true)
                    .setUserId(mUserId)
                    .setForegroundOnly(true)
                    .setReturnCredentials(true)
                    .show();

            if (!launched) {
                // TODO: This should be cleaned up. ChooseLockGeneric should provide a way of
                //  specifying arguments/requests, instead of relying on callers setting extras.
                intent.setClassName(SETTINGS_PACKAGE_NAME, ChooseLockGeneric.class.getName());
                intent.putExtra(ChooseLockGeneric.ChooseLockGenericFragment.HIDE_INSECURE_OPTIONS,
                        true);
                intent.putExtra(Intent.EXTRA_USER_ID, mUserId);
                intent.putExtra(ChooseLockSettingsHelper.EXTRA_KEY_REQUEST_GK_PW_HANDLE, true);
                intent.putExtra(ChooseLockSettingsHelper.EXTRA_KEY_FOR_FINGERPRINT, true);
                startActivityForResult(intent, CHOOSE_LOCK_GENERIC_REQUEST);
            }
        }

        private void addFirstFingerprint(@Nullable Long gkPwHandle) {
            Intent intent = new Intent();
            intent.setClassName(SETTINGS_PACKAGE_NAME,
                    FingerprintEnroll.InternalActivity.class.getName());
            intent.putExtra(EXTRA_FROM_SETTINGS_SUMMARY, true);
            intent.putExtra(SettingsBaseActivity.EXTRA_PAGE_TRANSITION_TYPE,
                    SettingsTransitionHelper.TransitionType.TRANSITION_SLIDE);

            intent.putExtra(Intent.EXTRA_USER_ID, mUserId);
            if (gkPwHandle != null) {
                intent.putExtra(ChooseLockSettingsHelper.EXTRA_KEY_GK_PW_HANDLE,
                        gkPwHandle.longValue());
            } else {
                intent.putExtra(ChooseLockSettingsHelper.EXTRA_KEY_CHALLENGE_TOKEN, mToken);
                intent.putExtra(BiometricEnrollBase.EXTRA_KEY_CHALLENGE, mChallenge);
            }

            if (mCalibrator != null) {
                intent.putExtras(mCalibrator.getExtrasForNextIntent());
            }

            startActivityForResult(intent, AUTO_ADD_FIRST_FINGERPRINT_REQUEST);
        }

        @VisibleForTesting
        void deleteFingerPrint(Fingerprint fingerPrint) {
            mRemovalSidecar.startRemove(fingerPrint, mUserId);
            String name = genKey(fingerPrint.getBiometricId());
            Preference prefToRemove = findPreference(name);
            if (prefToRemove != null) {
                prefToRemove.setEnabled(false);
            }
            updateAddPreference();
        }

        private void renameFingerPrint(int fingerId, String newName) {
            mFingerprintManager.rename(fingerId, mUserId, newName);
            if (!TextUtils.isEmpty(newName)) {
                mFingerprintsRenaming.put(fingerId, newName);
            }
            updatePreferences();
        }

        private final Runnable mRetryFingerprintRunnable = new Runnable() {
            @Override
            public void run() {
                if (getActivity() != null && !isDetached()) {
                    retryFingerprint();
                }
            }
        };

        private final Runnable mFingerprintLockoutReset = new Runnable() {
            @Override
            public void run() {
                mInFingerprintLockout = false;
                retryFingerprint();
            }
        };

        private boolean isPrivateProfile() {
            return Utils.isPrivateProfile(mUserId, getContext());
        }

        private String getAddFingerprintPreferenceKey() {
            return shouldShowExpressiveAddFingerprintPref()
                    ? KEY_FINGERPRINT_ADD_EXPRESSIVE : KEY_FINGERPRINT_ADD;
        }

        private boolean shouldShowExpressiveAddFingerprintPref() {
            return Flags.biometricsOnboardingEducation() && mIsExpressiveThemeStyle
                    && mFingerprintManager.hasEnrolledTemplates(mUserId);
        }

        public static class DeleteFingerprintDialog extends InstrumentedDialogFragment
                implements DialogInterface.OnClickListener {

            private static final String KEY_FINGERPRINT = "fingerprint";
            private Fingerprint mFp;
            private AlertDialog mAlertDialog;

            public static DeleteFingerprintDialog newInstance(Fingerprint fp,
                    FingerprintSettingsFragment target) {
                final DeleteFingerprintDialog dialog = new DeleteFingerprintDialog();
                final Bundle bundle = new Bundle();
                bundle.putParcelable(KEY_FINGERPRINT, fp);
                dialog.setArguments(bundle);
                dialog.setTargetFragment(target, 0 /* requestCode */);
                return dialog;
            }

            @Override
            public int getMetricsCategory() {
                return SettingsEnums.DIALOG_FINGERPRINT_DELETE;
            }

            @Override
            public Dialog onCreateDialog(Bundle savedInstanceState) {
                mFp = getArguments().getParcelable(KEY_FINGERPRINT);
                final String title = getString(R.string.fingerprint_delete_title, mFp.getName());
                final String message =
                        getString(R.string.fingerprint_v2_delete_message, mFp.getName());

                mAlertDialog = new AlertDialog.Builder(getActivity())
                        .setTitle(title)
                        .setMessage(message)
                        .setPositiveButton(
                                R.string.security_settings_fingerprint_enroll_dialog_delete,
                                this /* onClickListener */)
                        .setNegativeButton(R.string.cancel, null /* onClickListener */)
                        .create();
                return mAlertDialog;
            }

            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which == DialogInterface.BUTTON_POSITIVE) {
                    final int fingerprintId = mFp.getBiometricId();
                    Log.v(TAG, "Removing fpId=" + fingerprintId);
                    mMetricsFeatureProvider.action(getContext(),
                            SettingsEnums.ACTION_FINGERPRINT_DELETE,
                            fingerprintId);
                    FingerprintSettingsFragment parent
                            = (FingerprintSettingsFragment) getTargetFragment();
                    parent.deleteFingerPrint(mFp);
                    if (getBiometricsLogger() != null) {
                        final FingerprintManager fingerprintManager =
                                Utils.getFingerprintManagerOrNull(getContext());
                        getBiometricsLogger().logUnenrollmentSuccess(
                                BiometricsOnboardingProto.Modality.MODALITY_FINGERPRINT_VALUE,
                                parent.mUserId,
                                fingerprintManager.getEnrolledFingerprints(parent.mUserId).size());
                    }
                }
            }
        }

        private static InputFilter[] getFilters() {
            InputFilter filter = new InputFilter() {
                @Override
                public CharSequence filter(CharSequence source, int start, int end,
                        Spanned dest, int dstart, int dend) {
                    for (int index = start; index < end; index++) {
                        final char c = source.charAt(index);
                        // KXMLSerializer does not allow these characters,
                        // see KXmlSerializer.java:162.
                        if (c < 0x20) {
                            return "";
                        }
                    }
                    return null;
                }
            };
            return new InputFilter[]{filter};
        }

        public static class CheckEnrolledDialog extends InstrumentedDialogFragment {

            private static final String KEY_USER_ID = "user_id";
            private static final String KEY_SENSOR_PROPERTIES = "sensor_properties";
            private static final String EXTRA_FAILURE_COUNT = "failure_count";
            private static final int MAX_FAILURE_COUNT = 3;
            private int mUserId;
            private int mFailureCount;
            private @Nullable CancellationSignal mCancellationSignal;
            private @Nullable FingerprintSensorPropertiesInternal mSensorPropertiesInternal;

            @Override
            public @NonNull View onCreateView(
                    @NonNull LayoutInflater inflater,
                    @Nullable ViewGroup container,
                    @Nullable Bundle savedInstanceState) {
                if (savedInstanceState != null) {
                    mFailureCount = savedInstanceState.getInt(EXTRA_FAILURE_COUNT, 0);
                }
                return inflater.inflate(
                        R.layout.fingerprint_check_enrolled_dialog, container, false);
            }

            @Override
            public @NonNull Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
                final Dialog dialog = super.onCreateDialog(savedInstanceState);
                if (dialog != null) {
                    mUserId = getArguments().getInt(KEY_USER_ID);
                    mSensorPropertiesInternal =
                            getArguments().getParcelable(KEY_SENSOR_PROPERTIES);

                    // Remove the default dialog title bar
                    dialog.getWindow().requestFeature(Window.FEATURE_NO_TITLE);

                    dialog.setOnShowListener(dialogInterface -> {
                        final UdfpsCheckEnrolledView v =
                                dialog.findViewById(R.id.udfps_check_enrolled_view);
                        v.setSensorProperties(mSensorPropertiesInternal);
                        v.setOnTouchListener((view, event) -> {
                            Log.d(TAG, "CheckEnrollDialog dismissed: touch outside");
                            dialog.dismiss();
                            return false;
                        });
                    });
                }
                return dialog;
            }

            @Override
            public void onSaveInstanceState(@NonNull Bundle outState) {
                super.onSaveInstanceState(outState);
                outState.putInt(EXTRA_FAILURE_COUNT, mFailureCount);
            }

            @Override
            public void onStart() {
                super.onStart();
                if (getDialog() == null) {
                    return;
                }

                final Dialog dialog = getDialog();
                Window window = dialog.getWindow();
                WindowManager.LayoutParams params = window.getAttributes();

                // Make the dialog fullscreen
                params.width = WindowManager.LayoutParams.MATCH_PARENT;
                params.height = WindowManager.LayoutParams.MATCH_PARENT;
                params.layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                params.setFitInsetsTypes(0);
                window.setAttributes(params);
                window.getDecorView().getWindowInsetsController().hide(
                        WindowInsets.Type.statusBars());
                window.getDecorView().getWindowInsetsController().setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                window.setBackgroundDrawableResource(android.R.color.black);

                final TextView message =
                        dialog.findViewById(R.id.udfps_fingerprint_sensor_message);
                final FingerprintManager fpm = Utils.getFingerprintManagerOrNull(getContext());
                mCancellationSignal = new CancellationSignal();
                fpm.authenticate(
                        null /* crypto */,
                        mCancellationSignal,
                        new FingerprintManager.AuthenticationCallback() {
                            @Override
                            public void onAuthenticationError(
                                    int errorCode, @NonNull CharSequence errString) {
                                mMetricsFeatureProvider.action(
                                        getContext(),
                                        SettingsEnums.ACTION_CHECK_FINGERPRINT_SETTINGS,
                                        false);
                                dialog.dismiss();
                            }

                            @Override
                            public void onAuthenticationSucceeded(
                                    @NonNull FingerprintManager.AuthenticationResult result) {
                                int fingerId = result.getFingerprint().getBiometricId();
                                FingerprintSettingsFragment parent =
                                        (FingerprintSettingsFragment) getTargetFragment();
                                parent.highlightFingerprintItem(fingerId);
                                mMetricsFeatureProvider.action(
                                        getContext(),
                                        SettingsEnums.ACTION_CHECK_FINGERPRINT_SETTINGS,
                                        true);
                                dialog.dismiss();
                            }

                            @Override
                            public void onAuthenticationFailed() {
                                MSDLPlayerWrapper.INSTANCE.playToken(MSDLToken.FAILURE);
                                message.setText(R.string.fingerprint_check_enroll_not_recognized);
                                message.postDelayed(() -> {
                                    message.setText(R.string.fingerprint_check_enroll_touch_sensor);
                                }, 2000);
                                mFailureCount++;
                                if (mFailureCount >= MAX_FAILURE_COUNT) {
                                    Log.d(TAG, "CheckEnrollDialog dismissed: failed 3 times");
                                    dialog.dismiss();
                                }
                            }
                        },
                        null /* handler */,
                        mUserId);
            }

            @Override
            public void onDismiss(@NonNull DialogInterface dialog) {
                super.onDismiss(dialog);
                if (mCancellationSignal != null) {
                    mCancellationSignal.cancel();
                    mCancellationSignal = null;
                }
            }

            @Override
            public int getMetricsCategory() {
                return 0;
            }
        }

        public static class RenameDialog extends InstrumentedDialogFragment {

            private Fingerprint mFp;
            private ImeAwareEditText mDialogTextField;
            private AlertDialog mAlertDialog;
            private @Nullable DialogInterface.OnDismissListener mDismissListener;
            private boolean mDeleteInProgress;

            public void setDeleteInProgress(boolean deleteInProgress) {
                mDeleteInProgress = deleteInProgress;
            }

            @Override
            public void onCancel(DialogInterface dialog) {
                super.onCancel(dialog);
                if (mDismissListener != null) {
                    mDismissListener.onDismiss(dialog);
                }
            }

            @Override
            public Dialog onCreateDialog(Bundle savedInstanceState) {
                mFp = getArguments().getParcelable("fingerprint");
                final String fingerName;
                final int textSelectionStart;
                final int textSelectionEnd;
                if (savedInstanceState != null) {
                    fingerName = savedInstanceState.getString("fingerName");
                    textSelectionStart = savedInstanceState.getInt("startSelection", -1);
                    textSelectionEnd = savedInstanceState.getInt("endSelection", -1);
                } else {
                    fingerName = null;
                    textSelectionStart = -1;
                    textSelectionEnd = -1;
                }
                mAlertDialog = new AlertDialog.Builder(getActivity())
                        .setView(R.layout.fingerprint_rename_dialog)
                        .setPositiveButton(R.string.security_settings_fingerprint_enroll_dialog_ok,
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        final String newName =
                                                mDialogTextField.getText().toString();
                                        final CharSequence name = mFp.getName();
                                        if (!TextUtils.equals(newName, name)) {
                                            Log.d(TAG, "rename " + name + " to " + newName);
                                            mMetricsFeatureProvider.action(getContext(),
                                                    SettingsEnums.ACTION_FINGERPRINT_RENAME,
                                                    mFp.getBiometricId());
                                            FingerprintSettingsFragment parent
                                                    = (FingerprintSettingsFragment)
                                                    getTargetFragment();
                                            parent.renameFingerPrint(mFp.getBiometricId(),
                                                    newName);
                                        }
                                        if (mDismissListener != null) {
                                            mDismissListener.onDismiss(dialog);
                                        }
                                        dialog.dismiss();
                                    }
                                })
                        .create();
                mAlertDialog.setOnShowListener(new DialogInterface.OnShowListener() {
                    @Override
                    public void onShow(DialogInterface dialog) {
                        mDialogTextField = mAlertDialog.findViewById(R.id.fingerprint_rename_field);
                        CharSequence name = fingerName == null ? mFp.getName() : fingerName;
                        mDialogTextField.setText(name);
                        mDialogTextField.setFilters(getFilters());
                        if (textSelectionStart != -1 && textSelectionEnd != -1) {
                            mDialogTextField.setSelection(textSelectionStart, textSelectionEnd);
                        } else {
                            mDialogTextField.selectAll();
                        }
                        if (mDeleteInProgress) {
                            mAlertDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
                        }
                        mDialogTextField.requestFocus();
                        mDialogTextField.scheduleShowSoftInput();
                    }
                });
                return mAlertDialog;
            }

            public void setOnDismissListener(@NonNull DialogInterface.OnDismissListener listener) {
                mDismissListener = listener;
            }

            public void enableDelete() {
                mDeleteInProgress = false;
                if (mAlertDialog != null) {
                    mAlertDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
                }
            }

            @Override
            public void onSaveInstanceState(Bundle outState) {
                super.onSaveInstanceState(outState);
                if (mDialogTextField != null) {
                    outState.putString("fingerName", mDialogTextField.getText().toString());
                    outState.putInt("startSelection", mDialogTextField.getSelectionStart());
                    outState.putInt("endSelection", mDialogTextField.getSelectionEnd());
                }
            }

            @Override
            public int getMetricsCategory() {
                return SettingsEnums.DIALOG_FINGERPRINT_RENAME;
            }
        }

        public static class ConfirmLastDeleteDialog extends InstrumentedDialogFragment {

            private Fingerprint mFp;

            @Override
            public int getMetricsCategory() {
                return SettingsEnums.DIALOG_FINGERPINT_DELETE_LAST;
            }

            @Override
            public Dialog onCreateDialog(Bundle savedInstanceState) {
                mFp = getArguments().getParcelable("fingerprint");
                final boolean isProfileChallengeUser =
                        getArguments().getBoolean("isProfileChallengeUser");

                final String title = getString(R.string.fingerprint_delete_title, mFp.getName());
                final String message =
                        getString(R.string.fingerprint_v2_delete_message, mFp.getName());

                DevicePolicyManager devicePolicyManager =
                        getContext().getSystemService(DevicePolicyManager.class);
                String messageId =
                        isProfileChallengeUser ? WORK_PROFILE_FINGERPRINT_LAST_DELETE_MESSAGE
                                : UNDEFINED;
                int defaultMessageId = isProfileChallengeUser
                        ? R.string.fingerprint_last_delete_message_profile_challenge
                        : R.string.fingerprint_last_delete_message;

                final AlertDialog alertDialog = new AlertDialog.Builder(getActivity())
                        .setTitle(title)
                        .setMessage(devicePolicyManager.getResources().getString(
                                messageId,
                                () -> message + "\n\n" + getContext().getString(defaultMessageId)))
                        .setPositiveButton(
                                R.string.security_settings_fingerprint_enroll_dialog_delete,
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        FingerprintSettingsFragment parent
                                                = (FingerprintSettingsFragment) getTargetFragment();
                                        parent.deleteFingerPrint(mFp);
                                        dialog.dismiss();
                                    }
                                })
                        .setNegativeButton(
                                R.string.cancel,
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        dialog.dismiss();
                                    }
                                })
                        .create();
                return alertDialog;
            }
        }
    }

    public static class FingerprintPreference extends TwoTargetPreference {

        private static final long HIGHLIGHT_DURATION = 200L;
        private static final long RESET_HIGHLIGHT_DURATION = 15000L;

        private static final int ITEM_POSITION_TOP = 0;
        private static final int ITEM_POSITION_CENTER = 1;
        private static final int ITEM_POSITION_BOTTOM = 2;
        private static final int ITEM_POSITION_SINGLE = 3;

        private final OnDeleteClickListener mOnDeleteClickListener;

        private Fingerprint mFingerprint;
        private View mView;
        private View mDeleteView;

        @Nullable
        private ValueAnimator mHighlightAnimator;

        private final Runnable mClearHighlightRunnable = this::clearHighlight;

        public interface OnDeleteClickListener {
            void onDeleteClick(FingerprintPreference p);
        }

        public FingerprintPreference(Context context, OnDeleteClickListener onDeleteClickListener) {
            super(context);
            mOnDeleteClickListener = onDeleteClickListener;
        }

        public View getView() {
            return mView;
        }

        public void setFingerprint(Fingerprint item) {
            mFingerprint = item;
        }

        public Fingerprint getFingerprint() {
            return mFingerprint;
        }


        /** Start the highlight animation */
        public void startHighlight() {
            if (mView == null) {
                return;
            }
            clearHighlight();
            final int backgroundFrom = getBackgroundRes(false /* isHighlighted */);
            final int backgroundTo = getBackgroundRes(true /* isHighlighted */);
            if (backgroundFrom == 0 || backgroundTo == 0) {
                return;
            }

            final Drawable fromDrawable = getContext().getDrawable(backgroundFrom);
            final Drawable toDrawable = getContext().getDrawable(backgroundTo);
            if (fromDrawable == null || toDrawable == null) {
                return;
            }
            fromDrawable.mutate();
            toDrawable.mutate();
            toDrawable.setAlpha(0);

            final LayerDrawable layerDrawable = new LayerDrawable(
                    new Drawable[]{fromDrawable, toDrawable});
            layerDrawable.setPaddingMode(LayerDrawable.PADDING_MODE_STACK);
            mView.setBackground(layerDrawable);

            mHighlightAnimator = ValueAnimator.ofFloat(0f, 1f);
            mHighlightAnimator.setDuration(HIGHLIGHT_DURATION);
            mHighlightAnimator.setRepeatMode(ValueAnimator.REVERSE);
            mHighlightAnimator.setRepeatCount(4);
            mHighlightAnimator.addUpdateListener(animator -> {
                final float fraction = (float) animator.getAnimatedValue();
                toDrawable.setAlpha((int) (255 * fraction));
            });
            mHighlightAnimator.start();

            mView.postDelayed(mClearHighlightRunnable, RESET_HIGHLIGHT_DURATION);
        }

        /** Start the highlight animation for Sfps devices */
        public void startSfpsHighlight() {
            if (mView == null) {
                return;
            }
            final int backgroundRes = getBackgroundRes(true /* isHighlighted */);
            if (backgroundRes > 0) {
                mView.setBackgroundResource(backgroundRes);
                mView.postDelayed(mClearHighlightRunnable,
                        FingerprintSettingsFragment.RESET_HIGHLIGHT_DELAY_MS);
            }
        }

        /** Clear the highlight effect */
        public void clearHighlight() {
            if (mHighlightAnimator != null && mHighlightAnimator.isRunning()) {
                mHighlightAnimator.cancel();
                mHighlightAnimator = null;
            }

            if (mView == null) {
                return;
            }

            clearDescription();
            mView.removeCallbacks(mClearHighlightRunnable);
            final int backgroundRes = getBackgroundRes(false /* isHighlighted */);
            if (backgroundRes > 0) {
                mView.setBackgroundResource(backgroundRes);
            }
        }

        /** Clear the content description of the preference, as well as the a11y live region. **/
        public void clearDescription() {
            mView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
            mView.setContentDescription(null);
        }

        private int getItemPosition() {
            final PreferenceGroup parent = getParent();
            final int count = parent == null ? 0 : parent.getPreferenceCount();
            if (count > 0) {
                if (count == 1) {
                    return ITEM_POSITION_SINGLE;
                } else if (this == parent.getPreference(0)) {
                    return ITEM_POSITION_TOP;
                } else if (this == parent.getPreference(count - 1)) {
                    return ITEM_POSITION_BOTTOM;
                } else {
                    return ITEM_POSITION_CENTER;
                }
            }
            return -1;
        }

        @DrawableRes int getBackgroundRes(boolean isHighlighted) {
            if (SettingsThemeHelper.isExpressiveTheme(getContext())) {
                final int pos = getItemPosition();
                if (pos == ITEM_POSITION_SINGLE) {
                    return isHighlighted
                            ? com.android.settingslib.widget.theme.R.drawable
                            .settingslib_round_background_highlighted
                            : com.android.settingslib.widget.theme.R.drawable
                                    .settingslib_round_background;
                } else if (pos == ITEM_POSITION_TOP) {
                    return isHighlighted
                            ? com.android.settingslib.widget.theme.R.drawable
                            .settingslib_round_background_top_highlighted
                            : com.android.settingslib.widget.theme.R.drawable
                                    .settingslib_round_background_top;
                } else if (pos == ITEM_POSITION_BOTTOM) {
                    return isHighlighted
                            ? com.android.settingslib.widget.theme.R.drawable
                            .settingslib_round_background_bottom_highlighted
                            :  com.android.settingslib.widget.theme.R.drawable
                                    .settingslib_round_background_bottom;
                } else if (pos == ITEM_POSITION_CENTER) {
                    return isHighlighted
                            ? com.android.settingslib.widget.theme.R.drawable
                            .settingslib_round_background_center_highlighted
                            :  com.android.settingslib.widget.theme.R.drawable
                                    .settingslib_round_background_center;
                } else {
                    Log.w(TAG, "invalid index for fingerprint item");
                    return 0;
                }
            } else {
                return isHighlighted
                        ? R.drawable.preference_background_highlighted
                        : R.drawable.preference_background;
            }
        }

        @Override
        protected int getSecondTargetResId() {
            return R.layout.preference_widget_delete;
        }

        @Override
        public void onBindViewHolder(PreferenceViewHolder view) {
            super.onBindViewHolder(view);
            mView = view.itemView;
            final TextView title = (TextView) view.findViewById(android.R.id.title);
            mDeleteView = view.itemView.findViewById(R.id.delete_button);
            if (mFingerprint != null) {
                if (title != null) {
                    title.setContentDescription(
                            mFingerprint.getName().toString() + " " + getContext().getString(
                                    R.string.security_settings_fingerprint_rename_description));
                }
                mDeleteView.setContentDescription(
                        getContext().getString(R.string.delete)
                                + " " + mFingerprint.getName().toString());
            }
            mDeleteView.setOnClickListener(v -> {
                if (mOnDeleteClickListener != null) {
                    mOnDeleteClickListener.onDeleteClick(FingerprintPreference.this);
                }
            });
        }
    }
}
// LINT.ThenChange(FingerprintSettingsApiScreen.kt)
