---
name: douyin.com
display: TikTok
description: Products, price interfaces, and lucky bags for Douyin web livestream rooms; Mobile app store entry
domains: ["douyin.com", "jinritemai.com"]
aliases: ["TikTok", "Douyin Mall", "Douyin E-commerce", "douyin", "douyinshop"]
apps: ["douyin"]
open: douyin.com
mode: desktop
---
## What is it?
A short video platform, offering both an online store and livestream sales. Short videos, online stores, and live streaming are three distinct functions. On mobile phones, the corresponding Douyin app is `live.douyin.com`, while e-commerce products and stores are `jinritemai.com`.

## Pages and URLs
The web-based livestream room is under `live.douyin.com`.

## Features
- **Live Room Products**: Product data is returned via the interface, but the explanation card on the page does not always display.
  - `promotions/pop` response during product exchanges; The full product list is in the `promotions/page` response. Clicking "All Products" on the live room page will refresh it. Clicking on a single product card will leave the live room.
  - Each product has two IDs: `promotion_id` is the number of a listing in that event, and `product_id` is the product itself. The same product may be repeatedly taken off or taken off.
  - The unit of price field `min_price` is cents; Values of -1, 0, or missing fields all indicate no price was given, not 0 yuan. The price of the same product may differ in the pop and page responses.
  - Product links are subject to the redirect address provided in the response.
- **Live Room Lucky Bag**: Login required.
  - The lucky bag charm is located at the top left of the player, showing only the countdown and not the word "Lucky Bag"; The countdown keeps redrawing, and the hanger position changes, so you need to position it according to the page structure.
  - The lucky bag details interface can only be requested once when entering the live room; refreshing the page will not send it again; The appearance and drawing of lucky bags are pushed through the livestream.
  - Whether participation conditions have been met depends on the user's own status in the response; the `status` field included in the condition does not indicate completion or not. The password condition is in the response section, and the original text prevails. Some conditions require diamonds.
  - The draw results are only displayed on the page at the time of the draw and cannot be found afterward.

## Known Phenomena
- The interface returns empty, possibly due to risk control or not yet detected; it does not mean there are no products in the live stream.
- The product serial number on the screen cannot be used alone to identify the product; When the image is blurry or obscured, the serial number is easily correct.
