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
package com.android.settings.connecteddevice.usb;

import static android.hardware.usb.UsbPortStatus.DATA_ROLE_DEVICE;
import static android.hardware.usb.UsbPortStatus.POWER_ROLE_NONE;
import static android.hardware.usb.UsbPortStatus.POWER_ROLE_SOURCE;
import static android.service.usb.UsbPortStatusProto.DATA_ROLE_HOST;
import static android.service.usb.UsbPortStatusProto.DATA_ROLE_NONE;
import static android.service.usb.UsbPortStatusProto.POWER_ROLE_SINK;

import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.hardware.usb.UsbPort;
import android.hardware.usb.UsbPortStatus;
import android.net.TetheringManager;
import android.util.Log;

import android.os.UserHandle;
import android.os.UserManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.android.settings.R;

import java.util.List;
import java.util.Map;

/**
 * Provides access to underlying system USB functionality.
 */
public class UsbBackend {

    private static final String TAG = "UsbBackend";

    // extend this value from 3s to 4s because of switching data role
    // in USB driver side takes about 3s in some devices, plus the usb
    // port change event dispatching time, 3s is not enough.
    static final int PD_ROLE_SWAP_TIMEOUT_MS = 4000;
    static final int NONPD_ROLE_SWAP_TIMEOUT_MS = 15000;

    private final boolean mFileTransferRestrictedBySystem;
    private final boolean mTetheringRestrictedBySystem;
    private final boolean mMidiSupported;
    private final boolean mTetheringSupported;
    private final boolean mUVCEnabled;
    private final boolean mIsAdminUser;

    private final Context mContext;
    private final UsbManager mUsbManager;

    @Nullable
    private UsbPort mPort;
    @Nullable
    private UsbPortStatus mPortStatus;

    public UsbBackend(Context context) {
        this(context, (UserManager) context.getSystemService(Context.USER_SERVICE));
    }

    @VisibleForTesting
    public UsbBackend(Context context, UserManager userManager) {
        mContext = context;
        mUsbManager = mContext.getSystemService(UsbManager.class);

        mFileTransferRestrictedBySystem = isUsbFileTransferRestrictedBySystem(userManager);
        mTetheringRestrictedBySystem = isUsbTetheringRestrictedBySystem(userManager);
        mUVCEnabled = isUvcEnabled();
        mIsAdminUser = userManager.isAdminUser();

        mMidiSupported = mContext.getPackageManager().hasSystemFeature(PackageManager.FEATURE_MIDI);
        final TetheringManager tm = mContext.getSystemService(TetheringManager.class);
        mTetheringSupported = tm.isTetheringSupported();
        updatePorts();
    }

    public long getCurrentFunctions() {
        return mUsbManager.getCurrentFunctions();
    }

    public void setCurrentFunctions(long functions) {
        mUsbManager.setCurrentFunctions(functions);
    }

    public long getDefaultUsbFunctions() {
        return mUsbManager.getScreenUnlockedFunctions();
    }

    public void setDefaultUsbFunctions(long functions) {
        long cleanFunctions = functions & ~UsbManager.FUNCTION_ADB;
        if (UsbManager.areSettableFunctions(cleanFunctions)) {
            mUsbManager.setScreenUnlockedFunctions(cleanFunctions);
        } else {
            Log.w(TAG, "Attempt to set invalid default USB functions: "
                    + functions + " (cleansed: " + cleanFunctions + ")");
        }
    }

    public boolean areFunctionsSupported(long functions) {
        if ((!mMidiSupported && (functions & UsbManager.FUNCTION_MIDI) != 0)
                || (!mTetheringSupported && (functions & UsbManager.FUNCTION_RNDIS) != 0)) {
            return false;
        }
        return !(areFunctionsDisallowedBySystem(functions)
                || areFunctionsDisallowedByNonAdminUser(functions));
    }

    public int getPowerRole() {
        updatePorts();
        return mPortStatus == null ? POWER_ROLE_NONE : mPortStatus.getCurrentPowerRole();
    }

    public int getDataRole() {
        updatePorts();
        return mPortStatus == null ? DATA_ROLE_NONE : mPortStatus.getCurrentDataRole();
    }

    public void setPowerRole(int role) {
        int newDataRole = getDataRole();
        if (!areAllRolesSupported()) {
            switch (role) {
                case POWER_ROLE_SINK:
                    newDataRole = DATA_ROLE_DEVICE;
                    break;
                case POWER_ROLE_SOURCE:
                    newDataRole = DATA_ROLE_HOST;
                    break;
                default:
                    newDataRole = DATA_ROLE_NONE;
            }
        }
        if (mPort != null) {
            mPort.setRoles(role, newDataRole);
        }
    }

    public void setDataRole(int role) {
        int newPowerRole = getPowerRole();
        if (!areAllRolesSupported()) {
            switch (role) {
                case DATA_ROLE_DEVICE:
                    newPowerRole = POWER_ROLE_SINK;
                    break;
                case DATA_ROLE_HOST:
                    newPowerRole = POWER_ROLE_SOURCE;
                    break;
                default:
                    newPowerRole = POWER_ROLE_NONE;
            }
        }
        if (mPort != null) {
            mPort.setRoles(newPowerRole, role);
        }
    }

    public boolean areAllRolesSupported() {
        return mPort != null && mPortStatus != null
                && mPortStatus.isRoleCombinationSupported(POWER_ROLE_SINK, DATA_ROLE_DEVICE)
                && mPortStatus.isRoleCombinationSupported(POWER_ROLE_SINK, DATA_ROLE_HOST)
                && mPortStatus.isRoleCombinationSupported(POWER_ROLE_SOURCE, DATA_ROLE_DEVICE)
                && mPortStatus.isRoleCombinationSupported(POWER_ROLE_SOURCE, DATA_ROLE_HOST);
    }

    public boolean isSingleDataRoleSupported() {
        return mPort != null && mPortStatus != null
                && ((!mPortStatus
                .isRoleCombinationSupported(POWER_ROLE_SINK, DATA_ROLE_HOST)
                && !mPortStatus
                .isRoleCombinationSupported(POWER_ROLE_SOURCE, DATA_ROLE_HOST))
                || (!mPortStatus
                .isRoleCombinationSupported(POWER_ROLE_SINK, DATA_ROLE_DEVICE)
                && !mPortStatus
                .isRoleCombinationSupported(POWER_ROLE_SOURCE, DATA_ROLE_DEVICE)));
    }

    public boolean isSinglePowerRoleSupported() {
        return mPort != null && mPortStatus != null
                && ((!mPortStatus
                .isRoleCombinationSupported(POWER_ROLE_SINK, DATA_ROLE_DEVICE)
                && !mPortStatus
                .isRoleCombinationSupported(POWER_ROLE_SINK, DATA_ROLE_HOST))
                || (!mPortStatus
                .isRoleCombinationSupported(POWER_ROLE_SOURCE, DATA_ROLE_DEVICE)
                && !mPortStatus
                .isRoleCombinationSupported(POWER_ROLE_SOURCE, DATA_ROLE_HOST)));
    }

    public boolean isPciTunnelingEnabled() {
        return mUsbManager.isPciTunnelingEnabled();
    }

    public int getPciTunnelingControlAllowedStatus() {
        return mUsbManager.getPciTunnelingControlAllowedStatus();
    }

    /**
     * Enable PCI tunneling over USB.
     *
     * @param enable Allow PCI tunneling.
     */
    public void setPciTunnelingEnabled(boolean enable) {
        mUsbManager.setPciTunnelingEnabled(enable);
    }

    public Map<String, UsbDevice> getUsbDevices() {
        return mUsbManager.getDeviceList();
    }

    /**
     * Checks if a specific {@link UsbDevice} is currently connected.
     *
     * @param usbDevice - {@link UsbDevice} to check for connection status.
     * @return {@code true} if the device is currently connected and recognized by the system;
     *     {@code false} otherwise.
     */
    public boolean isUsbDeviceConnected(@NonNull UsbDevice usbDevice) {
        return getUsbDevices().containsKey(usbDevice.getDeviceName());
    }

    /**
     * Returns the list of packages that have permission to access the given {@link UsbDevice}.
     *
     * @param device - {@link UsbDevice} to check for permissions.
     * @return List of package names.
     */
    public List<String> getPackagesWithPermission(@NonNull UsbDevice device) {
        return mUsbManager.getPackagesWithPermission(device);
    }

    /**
     * Revokes access to the {@link UsbDevice} for the given app.
     *
     * @param device - {@link UsbDevice} to remove permissions from.
     * @param packageName - App that should have access revoked.
     */
    public void revokeDevicePermission(@NonNull UsbDevice device, @NonNull String packageName) {
        mUsbManager.revokePermission(device, packageName);
    }

    /**
     * Returns a user-friendly name for the given {@link UsbDevice}.
     *
     * <p>The name is determined in the following order of preference:
     *
     * <ol>
     *   <li>The product name of the device, if available.
     *   <li>A localized string containing the manufacturer name, if available.
     *   <li>A localized string containing the device's vendor ID and product ID as a fallback.
     * </ol>
     *
     * @param usbDevice the {@link UsbDevice} to get the name for.
     * @return a localized string representing the name of the USB device.
     */
    public String getDeviceName(@NonNull UsbDevice usbDevice) {
        if (usbDevice.getProductName() != null) {
            return usbDevice.getProductName();
        }

        if (usbDevice.getManufacturerName() != null) {
            return mContext.getString(
                    R.string.usb_device_name_unknown_with_manufacturer_name,
                    usbDevice.getManufacturerName());
        }

        return mContext.getString(
                R.string.usb_device_name_unknown_with_vendor_id_and_product_id,
                usbDevice.getVendorId(),
                usbDevice.getProductId());
    }

    public static String usbFunctionsToString(long functions) {
        // TODO replace with UsbManager.usbFunctionsToString once supported by Roboelectric
        return Long.toBinaryString(functions);
    }

    public static long usbFunctionsFromString(String functions) {
        // TODO replace with UsbManager.usbFunctionsFromString once supported by Roboelectric
        return Long.parseLong(functions, 2);
    }

    public static String dataRoleToString(int role) {
        return Integer.toString(role);
    }

    public static int dataRoleFromString(String role) {
        return Integer.parseInt(role);
    }

    /**
     * Returns the user restriction that's applied to {@code function} if it exists. Returns null if
     * there isn't a user restriction associated.
     *
     * @param function the USB function to check restriction for
     * @return user restriction that's associated withe the function
     */
    @Nullable
    public static String maybeGetUserRestriction(long function) {
        if ((function & UsbManager.FUNCTION_MTP) != 0
                || (function & UsbManager.FUNCTION_PTP) != 0) {
            return UserManager.DISALLOW_USB_FILE_TRANSFER;
        }
        if ((function & UsbManager.FUNCTION_RNDIS) != 0) {
            return UserManager.DISALLOW_CONFIG_TETHERING;
        }
        return null;
    }

    private static boolean isUsbFileTransferRestrictedBySystem(UserManager userManager) {
        return userManager.hasBaseUserRestriction(
                UserManager.DISALLOW_USB_FILE_TRANSFER, UserHandle.of(UserHandle.myUserId()));
    }

    private static boolean isUsbTetheringRestrictedBySystem(UserManager userManager) {
        return userManager.hasBaseUserRestriction(
                UserManager.DISALLOW_CONFIG_TETHERING, UserHandle.of(UserHandle.myUserId()));
    }

    private static boolean isUvcEnabled() {
        return UsbManager.isUvcSupportEnabled();
    }

    private boolean areFunctionsDisallowedBySystem(long functions) {
        return (mFileTransferRestrictedBySystem && ((functions & UsbManager.FUNCTION_MTP) != 0
                || (functions & UsbManager.FUNCTION_PTP) != 0))
                || (mTetheringRestrictedBySystem && ((functions & UsbManager.FUNCTION_RNDIS) != 0))
                || (!mUVCEnabled && ((functions & UsbManager.FUNCTION_UVC) != 0));
    }

    @VisibleForTesting
    boolean areFunctionsDisallowedByNonAdminUser(long functions) {
        return !mIsAdminUser && (functions & UsbManager.FUNCTION_RNDIS) != 0;
    }

    private void updatePorts() {
        mPort = null;
        mPortStatus = null;
        List<UsbPort> ports = mUsbManager.getPorts();
        // For now look for a connected port, in the future we should identify port in the
        // notification and pick based on that.
        final int N = ports.size();
        for (int i = 0; i < N; i++) {
            UsbPortStatus status = ports.get(i).getStatus();
            if (status.isConnected()) {
                mPort = ports.get(i);
                mPortStatus = status;
                break;
            }
        }
    }
}
