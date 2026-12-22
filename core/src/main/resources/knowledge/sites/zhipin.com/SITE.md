---
name: zhipin.com
display: Boss Zhipin
domains: ["zhipin.com"]
aliases: ["Zhipin.com"]
apps: ["boss-zhipin"]
open: www.zhipin.com
mode: desktop
pace: careful
description: Jobplace for job seekers,,Read the details of the position and the pay.
---
## What is it?
BOSSDirectly recruited web version, App(See `boss-zhipin`)

## Pages and Web sites
- Home Page:Open `https://www.zhipin.com/` ♪ Jumps to the front page of a city ♪,Like `/shenzhen/?seoRefer=index`;Top<Urban>[Switch]The city is a different place.
- Search:`https://www.zhipin.com/web/geek/jobs?query=<Encoding Keywords>&city=<City Code>`,Just open it.(Written `/web/geek/job?…` ♪ Jump to ♪ `/web/geek/jobs`). The page title is "Shanghai Recruitment"-…,This allows for a check of cities.
- The city code is... 9 Digits,Like the whole country. 100010000 101010100 101020100;See you in all the cities. `references/cities.md`
- Filter:Selected Filters on Page,The web site will add parameters.,Like work experience. 3-5Year `experience=105` `degree=203` 20-50K `salary=406` 100-499People `scale=303`;All the codes are here. `references/filters.md`
- Recommended positions:After login,`/web/geek/jobs` Open without search words is the list of recommendations for job search expectations.;`/web/geek/job-recommend` :(Position and city)+;Filter rows below labels()
- Details of positions:`/job_detail/<Post number>.html`,The number is a list of more than 20-digit letters. The link to each job in the list is this address.

## Functions
- **Position List**:,
- **List Data**:List from page by itself `POST /wapi/zpgeek/search/joblist.json`,Once. 15 Article,It was open twice in a row.(I'm sorry. 1–15  16–30 Article) `zpData` There's a... `resCount`(Total results)`hasMore``lid` and `jobList`;For each position, see the fields. `references/joblist-fields.md`,Pay is clear. `salaryDesc`("and it's like, "40-70K·15) web_capture
- **Details of positions**:Point position card in list,Details on the right side of the same page,Website remains unchanged;()();
- **Get in touch now.**:(All the cards can get is a link to the name of the office and the company.,Dot card is not shown in detail on the right);Search page and recommendation page for details on the right,Button in the line below the name of the position();Post details page at top of page,
- **Login**:`https://www.zhipin.com/web/user/`, App

## Interface
- Filter Items:`https://www.zhipin.com/wapi/zpgeek/search/job/condition.json`,Just open it as a web page. JSON,Yes. `experienceList``degreeList``salaryList``scaleList``stageList``jobTypeList` Wait.,Every one of them. `{code, name}`
- Urban:`https://www.zhipin.com/wapi/zpgeek/search/job/hot/city.json`(Hot city.)and `https://www.zhipin.com/wapi/zpCommon/data/cityGroup.json`(All cities,Group by Spellhead Letters),Same thing. JSON

## Known phenomena
- The payroll figures in the list and right-hand details are drawn in the website's own font.,The text read missing a number,-K·;The same position in the `joblist.json` It's... `salaryDesc`
- When not logged in:/,Lists Only Previous(Yeah. 4 Article),，
- When opening the search page for the first time,The site might be on first. `_security_check=1_<Timetamp>`,Pages are loaded and removed.
- ,
- The recommended list of jobs that are not relevant to the job search expectations.()
- App andBOSSApp
- Pay-selection is cross-counted.:Choose 20-50K Time,It's on the list. 11-22K
- :Page Popup A Box,,150bitBOSSCommunications，Take a break.，Come back tomorrow.～(The number of people you've seen is... 150),;Website remains unchanged,
- Too frequent or abnormally physical to trigger wind control.:(I've seen the wind code. 3137),
