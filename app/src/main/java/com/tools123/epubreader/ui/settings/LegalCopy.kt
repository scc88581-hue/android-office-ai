package com.tools123.epubreader.ui.settings

internal const val LEGAL_URL = "https://sites.google.com/view/aiofflinereaderprivacy"
internal const val LEGAL_EMAIL = "support@example.invalid"

internal fun legalPrivacy(english: Boolean) = if (english) listOf(
    "Reading on your device" to "NibFox opens the files you choose or grant it access to find. Reading progress, bookmarks, notes and chat history are stored on your device. Opening a book does not upload it.",
    "Offline translation and OCR" to "After the relevant models are downloaded, offline translation and text recognition run on your phone. The model host receives the download request.",
    "Online AI and attachments" to "Built-in chat and document Q&A send your request through the NibFox server to its model provider. Depending on the task, a request can include conversation history, document passages, images, web page content or text for speech. A full-document summary can send material from throughout the document. Consider the provider’s privacy policy before submitting sensitive material.",
    "Service availability" to "When connecting to the AI service, the server receives your public IP address. Online translation sends text and translation context to the AI service.",
    "Camera and photos" to "OCR processes photos and scanned pages on your device. When you attach an image for AI discussion or editing, the AI service receives that image.",
    "Web pages and browser automation" to "Websites receive ordinary browsing requests and any information you submit. During AI automation, page content and the task can be shared with the active model to choose the next action. The task runs in an isolated tab. You can stop it and take control.",
    "AI access and Google Play purchases" to "Our service uses a pseudonymous device identifier, operation identifiers and usage records to manage AI access and track usage. To verify or restore paid access, it checks purchase credentials with Google Play. Document content is not needed to verify a purchase.",
    "Feedback, sharing and deletion" to "Sending feedback submits your message, category and submission identifier to NibFox. Sharing sends the item to the app you choose. Empty Trash to permanently remove its contents. Clearing app data removes private local records. Public downloads, exported copies and records held by online services are separate.",
    "Advertising and background tasks" to "NibFox does not sell personal information or include advertising or third-party analytics SDKs. Translation and download tasks can use a foreground service and notifications so you can follow or stop them.",
    "Contact" to "For privacy questions or requests about data held by NibFox, email $LEGAL_EMAIL. Please omit passwords and private attachments. NibFox is not directed at children under 13. Updated 23 November 2026."
) else listOf(
    "打开一本书时" to "NibFox 读取你选择或授权扫描的文件。阅读进度、书签、笔记和会话记录保存在设备上。仅打开一本书不会上传正文。",
    "离线翻译与文字识别" to "下载相应模型后，离线翻译和 OCR 均在手机上处理。模型服务器会收到下载请求。",
    "在线 AI 会收到什么" to "使用自带会话和文档问答时，请求经 NibFox 服务器转发给模型服务商。根据任务，请求可能包含对话上下文、文档段落、图片、网页内容或朗读文本。总结整篇文档时，发送的片段可能覆盖全文。提交敏感材料前，请查看服务商的隐私政策。",
    "服务可用性" to "应用连接在线服务时，服务根据网络连接的公网 IP 判断所在地区。在线翻译会向 AI 服务发送文字及翻译上下文。",
    "拍照与相册" to "照片和扫描页的文字识别在设备上完成。你将图片附加到会话中提问或修图时，图片会发送给 AI 服务。",
    "网页与浏览器自动化" to "访问的网站会收到浏览请求和你在网页中提交的内容。执行浏览器自动化任务时，页面内容和任务要求可能发送给当前模型，用于判断下一步操作。任务在隔离标签页运行，你可以随时停止并接管。",
    "AI 权益与购买" to "服务端通过匿名设备标识、操作编号和使用记录管理 AI 权益并统计使用情况。购买或恢复权益时，服务端会向 Google Play 验证购买凭证。验单无需发送文档正文。",
    "反馈、分享与删除" to "发送反馈会将填写的文字、类别和提交编号交给 NibFox。分享会将所选内容交给你选定的应用。清空回收站会永久删除其中的文件。清除应用数据会移除本机私有记录；公共下载、导出副本和在线服务端记录另行管理。",
    "广告与后台任务" to "NibFox 不出售个人信息，未集成广告或第三方统计 SDK。翻译和下载任务可能使用前台服务和通知，方便你查看进度或停止任务。",
    "联系开发者" to "如需咨询隐私或请求处理 NibFox 服务端保存的数据，请联系 $LEGAL_EMAIL，邮件中请勿附上密码或私人文件。本应用不面向 13 岁以下儿童。更新于 2026 年 11 月 23 日。"
)

internal fun legalTerms(english: Boolean) = if (english) listOf(
    "Using NibFox" to "These terms apply to NibFox for Android. You may use the app on your device to read and process files you own or have permission to use. Copyright in files and illustrations stays with their rightsholders. Respect their rights when saving or sharing material.",
    "Free reading and paid features" to "Reading, editing and document tools are free. Built-in AI requires a subscription from the first request. The purchase screen lists the features included in each plan. Google Play shows the price and billing period before you confirm.",
    "AI subscriptions" to "Weekly and annual AI subscriptions renew until cancelled in Google Play under Payments and subscriptions. After cancellation, access continues for the paid period. Uninstalling NibFox does not cancel renewal. To restore a purchase, use the Google Play account that bought it.",
    "Check results before saving" to "OCR can misread characters. AI can omit details or make incorrect claims. Compare important results with the original. Keep a backup before editing, converting or encrypting important files. Layout may change during export. Permanently deleted files cannot be restored from Trash.",
    "Browser tasks and third parties" to "Only request actions you are authorized to perform. Browser automation runs in an isolated tab and restricts financial actions, launching external apps and invoking the system password manager. Check form fields and downloads before confirming. Websites and API providers apply their own terms.",
    "Rights and contact" to "Use of the app is licensed for personal use subject to these terms. Do not use it to infringe rights or gain unauthorized access. Mandatory consumer rights and liabilities that cannot be limited by law remain in effect. For questions about these terms, contact $LEGAL_EMAIL. Updated 23 November 2026."
) else listOf(
    "使用 NibFox" to "本条款适用于 Android 版 NibFox。你可以在自己的设备上阅读或处理你拥有或获准使用的文件。文件和插图的著作权归各自权利人所有，保存或分享时请遵守授权范围。",
    "免费阅读与付费权益" to "阅读、编辑及文档处理工具免费。在线 AI 从首次发送起需要订阅。各方案包含的功能可在购买页查看，价格和计费周期以确认付款前 Google Play 显示的信息为准。",
    "AI 订阅与恢复购买" to "AI 可按周或按年订阅，会自动续订，可在 Google Play 的「付款和订阅」中取消。取消后可使用至已付费周期结束。卸载 NibFox 不会取消续订。恢复购买时，请使用原购买所用的 Google Play 账号。",
    "保存前请核对结果" to "OCR 可能认错字，AI 回答也可能遗漏细节或给出错误结论。重要内容请对照原文核实。编辑、转换或加密重要文件前请保留备份，导出后的排版可能有变化。从回收站永久删除的文件无法通过应用恢复。",
    "浏览器任务与第三方服务" to "请只委托你有权执行的操作。浏览器自动化使用隔离标签页，并限制资金操作、唤起其他应用和调用系统密码管理器。确认提交表单或下载前，请核对页面内容。网站和 API 服务商各自的使用条款同样适用。",
    "权利与联系" to "开发者依本条款许可你个人使用本应用。请勿利用本应用侵害他人权利或进行未经授权的访问。你的法定消费者权利以及依法不能免除的责任仍然适用。条款相关问题请联系 $LEGAL_EMAIL。更新于 2026 年 11 月 23 日。"
)
