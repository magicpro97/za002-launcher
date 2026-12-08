package com.hcn.autocan.aidl;

/** Vendor declaration, copied from the unit's AutoCan.apk (transaction 1: String, 2: byte). */
interface ICustomDataCallBack {
    void CallBackDatatEventString(String value);
    void CallBackDatatEventByte(in byte[] value);
}
