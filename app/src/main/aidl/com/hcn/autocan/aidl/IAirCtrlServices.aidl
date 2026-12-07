package com.hcn.autocan.aidl;

import com.hcn.autocan.aidl.IAirCallBack;

/**
 * Vendor declaration, copied from the unit's AutoCan.apk. Only registerCallBack is used by this
 * app; airCtrl and unRegisterCallBack are here so the transaction codes stay in vendor order.
 */
interface IAirCtrlServices {
    void airCtrl(int ctrlId, int action);
    void registerCallBack(IAirCallBack callback);
    void unRegisterCallBack(IAirCallBack callback);
}
