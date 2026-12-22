package com.wangzan101.ultronpro.wechat

import com.wangzan101.ultronpro.channel.PreparedInboundImage
import com.wangzan101.ultronpro.channel.prepareInboundImage
import com.wangzan101.ultronpro.core.cap.wechat.WechatDownloadedImage

internal fun prepareWechatImage(image: WechatDownloadedImage): PreparedWechatImage =
    prepareInboundImage(image.bytes, image.extension)
