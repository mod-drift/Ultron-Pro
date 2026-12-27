package com.wangzan101.ultronpro.calls

import androidx.annotation.StringRes
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.calls.PhoneCallScene

/**
 * Frequently asked questions on all types of outbound calls. When the dialing task has a category (a call template with category is applied), add a line to the call prompt word,
 * ULTRON-PRO Think about how to answer first; tell the truth if you are not sure about the information that the owner did not provide or go back to confirm, do not make up the information. The prompt words are only divided into Chinese and English (the same as [CallPolicy.prompt]),
 * The category name on the interface is a string resource.
 */
internal object CallScenes {
    private val zh = mapOf(
        PhoneCallScene.Restaurant to "How many people are there, what time will they arrive on what day, is it a private room or a lobby, are there any taboos, is a deposit or minimum consumption required?",
        PhoneCallScene.Salon to "What project to do, who to appoint, what time to arrive, have you been here before?",
        PhoneCallScene.Hotel to "Booking number or name of the person making the reservation, check-in and check-out dates, room type, whether there are any fees for rescheduling or cancellation",
        PhoneCallScene.Delivery to "Tracking number, delivery address, recipient and phone number, when will the person be available, and whether it can be placed in a courier locker or post station",
        PhoneCallScene.Clinic to "What to see, first consultation or follow-up consultation, which day is convenient, should you make an appointment directly?",
        PhoneCallScene.Cancellation to "Account or registered mobile phone number, reason for cancellation, retention discounts, and refund methods",
        PhoneCallScene.Repair to "Specific address and room number, what the problem is, when is convenient for visit, visit fee and material fee",
        PhoneCallScene.CarService to "License plate, model, mileage, what projects to do, what time to arrive at the store, whether you want to pick up the car or have it delivered.",
    )
    private val en = mapOf(
        PhoneCallScene.Restaurant to "party size, date and arrival time, private room or main hall, dietary needs, deposit or minimum spend",
        PhoneCallScene.Salon to "which service, a preferred stylist, arrival time, whether you have been there before",
        PhoneCallScene.Hotel to "booking number or guest name, check-in and check-out dates, room type, fees for changing or cancelling",
        PhoneCallScene.Delivery to "tracking number, delivery address, recipient name and phone, when someone is home, whether a locker or pickup point is fine",
        PhoneCallScene.Clinic to "what the visit is for, first or follow-up visit, which day suits, whether to book right away",
        PhoneCallScene.Cancellation to "account or registered phone number, the reason for cancelling, a retention offer, how a refund is paid",
        PhoneCallScene.Repair to "exact address and unit, what the problem is, when someone can be home, call-out and parts fees",
        PhoneCallScene.CarService to "plate number, car model, mileage, which services, arrival time, whether pick-up and drop-off is needed",
    )

    fun commonAsksZh(scene: PhoneCallScene): String =
        "The other party on this type of call often asks: ${zh.getValue(scene)}. Think about how to answer first; do not make up information that is not in the target or background. Tell the truth and tell the truth if you are not sure or go back and confirm."

    fun commonAsksEn(scene: PhoneCallScene): String =
        "On this kind of call the other party often asks about: ${en.getValue(scene)}. Have answers ready; never invent details " +
            "that are not in the goal or background, and say you are not sure or will confirm later instead."

    @StringRes fun label(scene: PhoneCallScene): Int = when (scene) {
        PhoneCallScene.Restaurant -> R.string.call_scene_restaurant
        PhoneCallScene.Salon -> R.string.call_scene_salon
        PhoneCallScene.Hotel -> R.string.call_scene_hotel
        PhoneCallScene.Delivery -> R.string.call_scene_delivery
        PhoneCallScene.Clinic -> R.string.call_scene_clinic
        PhoneCallScene.Cancellation -> R.string.call_scene_cancellation
        PhoneCallScene.Repair -> R.string.call_scene_repair
        PhoneCallScene.CarService -> R.string.call_scene_car_service
    }
}
