package com.hcn.autocan.aidl;

import com.hcn.autocan.aidl.ICustomDataCallBack;

/**
 * Vendor declaration, copied from the unit's AutoCan.apk. Declaration order is the vendor's own
 * transaction order (dataCtrlString 1, dataCtrlByte 2, register 3, unRegister 4) - do not sort it.
 * Only registerDataCallBack is used here; the two ctrl calls exist so the codes stay vendor-true.
 */
interface ICustomDataServices {
    void dataCtrlString(String value);
    void dataCtrlByte(in byte[] value);
    void registerDataCallBack(ICustomDataCallBack callback);
    void unRegisterDataCallBack(ICustomDataCallBack callback);
}
