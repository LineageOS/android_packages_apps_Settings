/*
 * Copyright (C) 2016 The Android Open Source Project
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

package com.android.settings.deviceinfo;

import static android.app.supervision.flags.Flags.enableDevOptionsRestrictionOverride;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ecm.EnhancedConfirmationManager;
import android.app.settings.SettingsEnums;
import android.app.supervision.SupervisionManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager.NameNotFoundException;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;
import android.text.BidiFormatter;
import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.VisibleForTesting;
import androidx.preference.Preference;

import com.android.internal.logging.nano.MetricsProto.MetricsEvent;
import com.android.settings.R;
import com.android.settings.Utils;
import com.android.settings.biometrics.IdentityCheckBiometricErrorDialog;
import com.android.settings.core.BasePreferenceController;
import com.android.settings.core.InstrumentedPreferenceFragment;
import com.android.settings.flags.Flags;
import com.android.settings.overlay.FeatureFactory;
import com.android.settings.password.ChooseLockSettingsHelper;
import com.android.settings.password.ConfirmDeviceCredentialActivity;
import com.android.settings.supervision.ConfirmSupervisionCredentialsActivity;
import com.android.settings.supervision.SupervisionBypassUtils;
import com.android.settingslib.RestrictedLockUtils;
import com.android.settingslib.RestrictedLockUtilsInternal;
import com.android.settingslib.core.instrumentation.MetricsFeatureProvider;
import com.android.settingslib.core.lifecycle.LifecycleObserver;
import com.android.settingslib.core.lifecycle.events.OnStart;
import com.android.settingslib.development.DevelopmentSettingsEnabler;
import com.android.settingslib.utils.StringUtil;

import com.google.android.setupcompat.util.WizardManagerHelper;

public class BuildNumberPreferenceController extends BasePreferenceController implements
        LifecycleObserver, OnStart {

    static final int TAPS_TO_BE_A_DEVELOPER = 7;
    static final int REQUEST_CONFIRM_PASSWORD_FOR_DEV_PREF = 100;
    static final int REQUEST_IDENTITY_CHECK_FOR_DEV_PREF = 101;
    static final int REQUEST_CONFIRM_SUPERVISION_FOR_DEV_PREF = 102;

    private static final String TAG = "BuildNumberPrefCtrl";

    private Activity mActivity;
    private InstrumentedPreferenceFragment mFragment;
    private final UserManager mUm;
    private final MetricsFeatureProvider mMetricsFeatureProvider;

    private Toast mDevHitToast;
    private RestrictedLockUtils.EnforcedAdmin mDebuggingFeaturesDisallowedAdmin;
    private boolean mDebuggingFeaturesDisallowedBySystem;
    private int mDevHitCountdown;
    private boolean mProcessingLastDevHit;

    public BuildNumberPreferenceController(Context context, String key) {
        super(context, key);
        mUm = (UserManager) context.getSystemService(Context.USER_SERVICE);
        mMetricsFeatureProvider = FeatureFactory.getFeatureFactory().getMetricsFeatureProvider();
    }

    public void setHost(InstrumentedPreferenceFragment fragment) {
        mFragment = fragment;
        mActivity = fragment.getActivity();
    }

    @Override
    public CharSequence getSummary() {
        return BidiFormatter.getInstance().unicodeWrap(Build.DISPLAY);
    }

    @Override
    public void onStart() {
        mDebuggingFeaturesDisallowedAdmin = RestrictedLockUtilsInternal.checkIfRestrictionEnforced(
                mContext, UserManager.DISALLOW_DEBUGGING_FEATURES, UserHandle.myUserId());
        mDebuggingFeaturesDisallowedBySystem = RestrictedLockUtilsInternal.hasBaseUserRestriction(
                mContext, UserManager.DISALLOW_DEBUGGING_FEATURES, UserHandle.myUserId());
        if (enableDevOptionsRestrictionOverride() && mProcessingLastDevHit) {
            mProcessingLastDevHit = false;
        } else {
            mDevHitCountdown = DevelopmentSettingsEnabler.isDevelopmentSettingsEnabled(mContext)
                    ? -1 : TAPS_TO_BE_A_DEVELOPER;
        }
        mDevHitToast = null;
    }

    @Override
    public int getAvailabilityStatus() {
        return AVAILABLE;
    }

    @Override
    public boolean useDynamicSliceSummary() {
        return true;
    }

    @Override
    public boolean handlePreferenceTreeClick(Preference preference) {
        if (!TextUtils.equals(preference.getKey(), getPreferenceKey())) {
            return false;
        }
        if (isUserAMonkey()) {
            return false;
        }
        // Don't enable developer options for secondary non-demo users.
        if (!(mUm.isAdminUser() || mUm.isDemoUser())) {
            mMetricsFeatureProvider.action(
                    mContext, SettingsEnums.ACTION_SETTINGS_BUILD_NUMBER_PREF);
            return false;
        }

        // Don't enable developer options until device has been provisioned
        if (!WizardManagerHelper.isDeviceProvisioned(mContext)) {
            mMetricsFeatureProvider.action(
                    mContext, SettingsEnums.ACTION_SETTINGS_BUILD_NUMBER_PREF);
            return false;
        }

        if (mUm.hasUserRestriction(UserManager.DISALLOW_DEBUGGING_FEATURES)) {
            boolean isSupervisionOnly = enableDevOptionsRestrictionOverride()
                    && SupervisionBypassUtils.isRestrictionOnlyEnforcedBySupervision(
                            mContext, UserManager.DISALLOW_DEBUGGING_FEATURES);

            if (isSupervisionOnly) {
                if (mDevHitCountdown > 1) {
                    return handleCountdown();
                }

                if (tryLaunchSupervisionCredentialsIntent()) {
                    return false;
                }
            }

            handleAdminDisallowedRestriction();
            return false;
        }

        return handleCountdown();
    }

    private boolean tryLaunchSupervisionCredentialsIntent() {
        SupervisionManager supervisionManager = mContext.getSystemService(SupervisionManager.class);
        if (supervisionManager == null) {
            return false;
        }
        Intent intent = supervisionManager.createConfirmSupervisionCredentialsIntent();
        if (intent == null) {
            return false;
        }
        intent.putExtra(ConfirmSupervisionCredentialsActivity.EXTRA_FORCE_CONFIRMATION, true);
        intent.putExtra(
                Settings.EXTRA_SUPERVISION_RESTRICTION,
                UserManager.DISALLOW_DEBUGGING_FEATURES);
        mProcessingLastDevHit = true;
        mFragment.startActivityForResult(intent, REQUEST_CONFIRM_SUPERVISION_FOR_DEV_PREF);
        return true;
    }

    private void handleAdminDisallowedRestriction() {
        // Route to active device admin to lift the debugging restriction.
        if (mDebuggingFeaturesDisallowedAdmin != null
                && mDebuggingFeaturesDisallowedAdmin.component != null) {
            final Intent requestDebugFeatures = new Intent()
                    .setPackage(mDebuggingFeaturesDisallowedAdmin.component
                            .getPackageName())
                    .setAction("com.android.settings.action.REQUEST_DEBUG_FEATURES");
            final ResolveInfo resolveInfo = mContext.getPackageManager()
                    .resolveActivity(requestDebugFeatures, 0);
            if (resolveInfo != null) {
                mContext.startActivity(requestDebugFeatures);
                return;
            }
        }
        if (mDebuggingFeaturesDisallowedAdmin != null
                && !mDebuggingFeaturesDisallowedBySystem) {
            RestrictedLockUtils.sendShowAdminSupportDetailsIntent(mContext,
                    mDebuggingFeaturesDisallowedAdmin);
        }
        mMetricsFeatureProvider.action(
                mContext, SettingsEnums.ACTION_SETTINGS_BUILD_NUMBER_PREF);
    }


  private boolean handleCountdown() {
        if (mDevHitCountdown > 0) {
            mDevHitCountdown--;

            if (mDevHitCountdown == 0 && !mProcessingLastDevHit) {
                // Add 1 count back, then start password confirmation flow.
                mDevHitCountdown++;

                if (Flags.unknownCallDeveloperOptionsBlocking()) {
                    try {
                        final EnhancedConfirmationManager ecm =
                                mContext.getSystemService(EnhancedConfirmationManager.class);
                        if (ecm != null && ecm.isRestricted(mContext.getPackageName(),
                                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)) {
                            final Intent intent = ecm.createRestrictedSettingDialogIntent(
                                    mContext.getPackageName(),
                                    Settings.Global.DEVELOPMENT_SETTINGS_ENABLED);
                            mContext.startActivity(intent);
                            mDevHitCountdown = TAPS_TO_BE_A_DEVELOPER;
                            return true;
                        }
                    } catch (NameNotFoundException e) {
                        Log.e(TAG, "Failed to check ecm restriction", e);
                    }
                }

                final String title = mContext
                        .getString(R.string.unlock_set_unlock_launch_picker_title);
                final ChooseLockSettingsHelper.Builder builder =
                        new ChooseLockSettingsHelper.Builder(mActivity, mFragment);
                mProcessingLastDevHit = builder
                        .setRequestCode(REQUEST_CONFIRM_PASSWORD_FOR_DEV_PREF)
                        .setTitle(title)
                        .show();

                if (!mProcessingLastDevHit) {
                    enableDevelopmentSettings();
                }
                mMetricsFeatureProvider.action(
                        mMetricsFeatureProvider.getAttribution(mActivity),
                        MetricsEvent.FIELD_SETTINGS_BUILD_NUMBER_DEVELOPER_MODE_ENABLED,
                        mFragment.getMetricsCategory(),
                        null,
                        mProcessingLastDevHit ? 0 : 1);
            } else if (mDevHitCountdown > 0
                    && mDevHitCountdown < (TAPS_TO_BE_A_DEVELOPER - 2)) {
                if (mDevHitToast != null) {
                    mDevHitToast.cancel();
                }
                mDevHitToast = Toast.makeText(mContext,
                        StringUtil.getIcuPluralsString(mContext, mDevHitCountdown,
                                R.string.show_dev_countdown_cm),
                        Toast.LENGTH_SHORT);
                mDevHitToast.show();
            }

            mMetricsFeatureProvider.action(
                    mMetricsFeatureProvider.getAttribution(mActivity),
                    MetricsEvent.FIELD_SETTINGS_BUILD_NUMBER_DEVELOPER_MODE_ENABLED,
                    mFragment.getMetricsCategory(),
                    null,
                    0);
        } else if (mDevHitCountdown < 0) {
            if (mDevHitToast != null) {
                mDevHitToast.cancel();
            }
            mDevHitToast = Toast.makeText(mContext, R.string.show_dev_already_cm,
                    Toast.LENGTH_LONG);
            mDevHitToast.show();
            mMetricsFeatureProvider.action(
                    mMetricsFeatureProvider.getAttribution(mActivity),
                    MetricsEvent.FIELD_SETTINGS_BUILD_NUMBER_DEVELOPER_MODE_ENABLED,
                    mFragment.getMetricsCategory(),
                    null,
                    1);
        }
        return true;
    }

    /**
     * Handles password confirmation result.
     *
     * @return if activity result is handled.
     */
    public boolean onActivityResult(int requestCode, int resultCode, Intent data) {
        if (enableDevOptionsRestrictionOverride()
                && requestCode == REQUEST_CONFIRM_SUPERVISION_FOR_DEV_PREF) {
            mProcessingLastDevHit = false;
            if (resultCode == Activity.RESULT_OK) {
                handleCountdown();
            } else {
                // Reset countdown if canceled or crashed
                mDevHitCountdown = TAPS_TO_BE_A_DEVELOPER;
            }
            return true;
        }

        switch (requestCode) {
            case REQUEST_CONFIRM_PASSWORD_FOR_DEV_PREF:
                if (resultCode == Activity.RESULT_OK) {
                    final int userId = mContext.getUserId();
                    final Utils.BiometricStatus biometricAuthStatus =
                            Utils.requestBiometricAuthenticationForMandatoryBiometrics(mContext,
                                    false /* biometricsAuthenticationRequested */,
                                    userId);
                    if (biometricAuthStatus != Utils.BiometricStatus.NOT_ACTIVE) {
                        Utils.launchBiometricPromptForMandatoryBiometrics(mFragment,
                                REQUEST_IDENTITY_CHECK_FOR_DEV_PREF,
                                userId, false /* hideBackground */);
                    } else {
                        enableDevelopmentSettings();
                    }
                }
                mProcessingLastDevHit = false;
                return true;

            case REQUEST_IDENTITY_CHECK_FOR_DEV_PREF:
                if (resultCode == Activity.RESULT_OK) {
                    enableDevelopmentSettings();
                } else if (resultCode
                        == ConfirmDeviceCredentialActivity.BIOMETRIC_LOCKOUT_ERROR_RESULT) {
                    IdentityCheckBiometricErrorDialog.showBiometricErrorDialog(
                            mFragment.getActivity(),
                            Utils.BiometricStatus.LOCKOUT,
                            true /* twoFactorAuthentication */);
                }
                mProcessingLastDevHit = false;
                return true;

            default:
                // If it's none of the above, we don't handle it
                return false;
        }
    }


    /**
     * Enables development settings. Only call this after confirming password.
     */
    private void enableDevelopmentSettings() {
        mDevHitCountdown = enableDevOptionsRestrictionOverride() ? -1 : 0;
        mProcessingLastDevHit = false;
        DevelopmentSettingsEnabler.setDevelopmentSettingsEnabled(mContext, true);

        if (enableDevOptionsRestrictionOverride()
                && SupervisionBypassUtils.isRestrictionOnlyEnforcedBySupervision(
                        mContext, UserManager.DISALLOW_DEBUGGING_FEATURES)) {
            final SupervisionManager supervisionManager =
                    mContext.getSystemService(SupervisionManager.class);
            if (supervisionManager != null) {
                try {
                    supervisionManager.setUserRestrictionForUser(
                            mContext.getUserId(),
                            UserManager.DISALLOW_DEBUGGING_FEATURES,
                            false /* enabled */);
                } catch (RuntimeException e) {
                    Log.e(TAG, "Failed to clear supervision restriction", e);
                }
            }
        }

        if (mDevHitToast != null) {
            mDevHitToast.cancel();
        }
        mDevHitToast = Toast.makeText(mContext, R.string.show_dev_on_cm,
                Toast.LENGTH_LONG);
        mDevHitToast.show();

        FeatureFactory.getFeatureFactory().getSearchFeatureProvider().sendPreIndexIntent(mContext);
    }

    @VisibleForTesting
    protected boolean isUserAMonkey() {
        return ActivityManager.isUserAMonkey();
    }
}
