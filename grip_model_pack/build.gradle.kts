plugins {
  id("com.android.asset-pack")
}

assetPack {
  packName.set("grip_model_pack")
  dynamicDelivery {
    deliveryType.set("install-time")
  }
}
