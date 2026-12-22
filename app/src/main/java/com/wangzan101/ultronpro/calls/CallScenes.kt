package com.wangzan101.ultronpro.calls

import androidx.annotation.StringRes
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.calls.PhoneCallScene

/**
 * Frequently asked questions on various outbound calls. When the dialing task has a category (a call template with category is applied), add a line to the call prompt word,
 * ULTRON-PRO Think about how to answer first; tell the truth if you are not sure about the information that the owner did not give or go back to confirm, do not make up. The prompt words are only divided into Chinese and English (the same as [CallPolicy.prompt]),
 * The category name on the interface is a string resource.
 */
internal object CallScenes {
    private val zh = mapOf(
        PhoneCallScene.Restaurant to "What time are you gonna be there, the room or the hall, no taboos, no down payment or minimum consumption?",
        PhoneCallScene.Salon to "What's the project, who's assigned, what time is it? Have you been here before?",
        PhoneCallScene.Hotel to "Name of order number or person booking, date of admission and departure, type of house, change of date or cancellation of fee",
        PhoneCallScene.Delivery to "Single number, in-receiving address, recipient and telephone, when, delivery cabinet or station",
        PhoneCallScene.Clinic to "What are you looking at, first or second?",
        PhoneCallScene.Cancellation to "Account number or registered mobile number, why is it cancelled, offer a retention discount, refund",
        PhoneCallScene.Repair to "Address and room number, what questions, when to get to the door, door fees and materials",
        PhoneCallScene.CarService to "License plates, models, miles, what kind of projects, what time do you have to come to the store, pick up a delivery car?",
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
        "The other party on this type of call often asks: ${zh.getValue(scene)}. Think about how to answer first; do not make up information that is not in the target or background. Tell the truth and tell the truth if you are not sure or go back and confirm. "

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
