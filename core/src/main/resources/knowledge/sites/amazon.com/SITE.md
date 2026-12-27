---
name: amazon.com
display: Amazon
domains: ["amazon.com", "amazon.sg", "amazon.co.uk", "amazon.de", "amazon.co.jp"]
aliases: ["Amazon", "Amazon"]
apps: ["amazon"]
open: amazon.com
mode: desktop
description: Cross-border e-commerce platforms: search for products, view prices, variants, and inventory, and add items to the shopping cart.
---
## What is it?

Global e-commerce platform. Each country site (.com, .sg, .co.uk, .de, .co.jp) is an independent rack with different prices, inventory, currencies, and distribution.

## Pages and URLs

- Search: Open the `/s?k=<Keywords>` on the target country's site, and the keywords must be URL-encoded.
- Product details: clean links based on ASIN. Cards on the search page may be rewritten by ads.
- When no region is specified, sites will naturally fall to a country based on the visitor's location.

## Features

- **Search**: Publicly available for viewing. Each result has an ASIN, title, price and currency, rating and number of reviews, and ad slots are marked.
- **Product Details**: The buybox contains the main price, inventory, and seller conditions; Quotes from second-hand and third-party sellers are listed separately. For products with variants (colors, specifications, etc.), the initial price corresponds only to the default selected item; after choosing another item, the price and inventory change.
- **Add to Cart**: The Add to Cart button on the detail page; After success, the page displays the Added to Cart prompt.

## Known Phenomena

- Regional redirects cause pages to become undervalued or display currencies like SGD or GBP.
- After adding the product, there is a delay in the corner numbers and button colors, so they may not update immediately.
- When the page structure is redesigned or when a human-machine verification pop-up appears, product information cannot be read.
