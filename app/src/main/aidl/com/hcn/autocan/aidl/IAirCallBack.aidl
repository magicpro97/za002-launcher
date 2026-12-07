package com.hcn.autocan.aidl;

import com.hcn.autocan.hiworld.gm.air.AIR;

/** Vendor declaration, copied from the unit's AutoCan.apk (transaction 1, not oneway). */
interface IAirCallBack {
    void CallBackEvent(in AIR air);
}
