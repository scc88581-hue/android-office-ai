import { getVisibleMessages } from '../../services/chat/branches.js'
import { resultId, toggleSearch, useReader } from '../../services/reader.js'
import clsx from 'clsx'
import { memo, useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import {
  IconPaperclipOutline16,
  IconSendOutline16,
  IconStopFill16,
} from '../base/icons.js'
import { useSettings } from '../../services/settings.js'
import { useIsMobile } from '../../app/viewport.js'
import { initChat, selectSession, sendMessage, stopReply, useChatStore } from '../../services/chat/store.js'
import {
  addDraftFiles,
  EMPTY_DRAFT,
  getDraft,
  prepareDraftMessage,
  removeDraftAttachment,
  retryDraftAttachment,
  setDraftText,
  setDraftPage,
  useDrafts,
} from '../../services/chat/drafts.js'
import { stopReadAloud } from '../../services/speech/readAloud.js'
import { Modal } from '../base/Modal.js'
import { Button } from '../base/Button.js'
import { IconButton } from '../base/IconButton.js'
import { ensureApiKey } from '../settings/settingsDialogState.js'
import { DragMask, useFileDrop } from './DragMask.js'
import { showToast } from '../base/toastState.js'
import { ACCEPT, DOCUMENT_ACCEPT, useUploads } from '../../services/attachments.js'
import { DraftAttachments } from './DraftAttachments.js'
import { useVoiceInput } from './useVoiceInput.js'
import { Spectrum } from './Spectrum.js'
import { translate, useTranslate } from '../../i18n/index.js'
import styles from './ChatInput.module.css'

window.attachBrowserPage = json => {
  const page = JSON.parse(json)
  if (!/^https?:\/\//i.test(page.url)) return false
  void initChat().then(() => {
    if (page.chatId && useChatStore.getState().sessions.some(s => s.id === page.chatId)) selectSession(page.chatId)
    setDraftPage(useChatStore.getState().activeId, page)
  })
  return true
}

window.readerIndexedFileReady = json => {
  const result = JSON.parse(json) as {session:string;name:string;mime:string;data:string}
  const current = useChatStore.getState()
  if (current.activeId !== result.session || current.streaming[result.session]) return
  const bytes = Uint8Array.from(atob(result.data), c => c.charCodeAt(0))
  const error = addDraftFiles(result.session, [new File([bytes], result.name, {type:result.mime})], useSettings.getState().apiKey ?? '')
  if (error) showToast(translate(error.key, error.params))
  else { useReader.setState({browserOn:false}); showToast(translate('indexedFileSelected')) }
}

/** 输入框：自适应高度的文本框 + 文件 + 深度思考与智能搜索开关 + 语音输入 + 发送 / 停止 */
export const ChatInput = memo(function ChatInput({ sessionId }: { sessionId: string | null }) {
  // 切换目标时释放录音、转写和 DOM 状态；文字与附件由草稿服务保留。
  return <Input key={sessionId === null ? 'new' : `session:${sessionId}`} sessionId={sessionId} />
})

const Input = ({ sessionId }: { sessionId: string | null }) => {
  const t = useTranslate()
  const draft = useDrafts((state) => state.drafts.get(sessionId) ?? EMPTY_DRAFT)
  const { text, attachments } = draft
  const setText = (value: string) => setDraftText(sessionId, value)
  const draftReady = useUploads((state) => prepareDraftMessage(draft, state.tasks) !== null)
  const streaming = useChatStore(
    (state) => sessionId !== null && Object.hasOwn(state.streaming, sessionId)
  )
  const models = useReader()
  const [attachmentMenu, setAttachmentMenu] = useState(false)
  const [showBrowserNotice, setShowBrowserNotice] = useState(false)
  const browserNoticeKey = 'reader.browserAutomationNotice.v3'
  const enableBrowser = () => {
    useReader.setState({browserOn:true})
    showToast(t('noticeEnabled'))
  }
  useEffect(() => {
    if (!attachmentMenu) return
    const dismiss = () => setAttachmentMenu(false)
    const outside = (event: PointerEvent) => {
      const el = event.target as Element
      if (!el.closest('#reader-attachment-menu') && !el.closest('[data-attachment-toggle]')) dismiss()
    }
    window.addEventListener('reader-close-attachments', dismiss)
    document.addEventListener('pointerdown', outside)
    return () => {
      window.removeEventListener('reader-close-attachments', dismiss)
      document.removeEventListener('pointerdown', outside)
    }
  }, [attachmentMenu])
  const requestBrowser = useCallback(() => {
    if (useReader.getState().browserOn) return
    if (localStorage.getItem(browserNoticeKey) === 'accepted') enableBrowser()
    else setShowBrowserNotice(true)
  }, [])
  useEffect(() => {
    function chooseBrowser() {
      if (attachments.length) { showToast(t('noticeRemove')); return }
      if (models.identity === 'local') {
        showToast(t('noticeOnline'))
      } else requestBrowser()
    }
    window.addEventListener('reader-request-browser', chooseBrowser)
    return () => window.removeEventListener('reader-request-browser', chooseBrowser)
  }, [models.identity, attachments.length, requestBrowser])
  const previousImage = useChatStore(state => {
    const session = sessionId && state.sessionCache[sessionId]
    if (!session) return false
    const last = getVisibleMessages(session).at(-1)
    return last?.role === 'assistant' && last.blocks.some(block => block.type === 'text' && resultId(block.text))
  })
  const editing = attachments.length ? attachments.some(item => item.editImage) : previousImage
  const importingHistory = useChatStore((state) => state.importingHistory)
  const isMobile = useIsMobile()

  const fileInputRef = useRef<HTMLInputElement>(null)
  const textareaRef = useRef<HTMLTextAreaElement>(null)
  const togglesRef = useRef<HTMLDivElement>(null)

  useLayoutEffect(() => {
    const toggles = togglesRef.current
    if (!toggles) {
      return
    }

    const updateLabels = () => {
      toggles.classList.remove(styles.collapsedToggles)
      toggles.classList.toggle(styles.collapsedToggles, toggles.scrollWidth > toggles.clientWidth)
    }

    updateLabels()
    const observer = new ResizeObserver(updateLabels)
    observer.observe(toggles)
    return () => observer.disconnect()
  }, [t])

  const acceptFiles = (files: File[], editImage = false) => {
    if (files.length === 0 || useChatStore.getState().importingHistory || !ensureApiKey()) {
      return
    }
    const error = addDraftFiles(sessionId, files, useSettings.getState().apiKey ?? '', editImage)
    if (error) {
      showToast(error)
    }
  }
  const retryFile = useCallback(
    (id: string) => {
      if (!useChatStore.getState().importingHistory && ensureApiKey()) {
        retryDraftAttachment(sessionId, id, useSettings.getState().apiKey ?? '')
      }
    },
    [sessionId]
  )
  const removeFile = useCallback(
    (id: string) => {
      if (!useChatStore.getState().importingHistory) {
        removeDraftAttachment(sessionId, id)
      }
    },
    [sessionId]
  )
  const dragging = useFileDrop(acceptFiles)

  /** 转写结果插入到光标处，并把光标移到插入内容之后 */
  const voice = useVoiceInput((transcript) => {
    const textarea = textareaRef.current
    const current = getDraft(sessionId).text
    const start = textarea?.selectionStart ?? current.length
    const end = textarea?.selectionEnd ?? current.length
    setText(current.slice(0, start) + transcript + current.slice(end))
    requestAnimationFrame(() => {
      textarea?.focus({ preventScroll: true })
      textarea?.setSelectionRange(start + transcript.length, start + transcript.length)
    })
  })

  // 欢迎页导入后会话 ID 不变，不能依赖卸载取消语音；订阅开始事件也覆盖快速完成的导入。
  const cancelVoice = voice.cancel
  useEffect(
    () =>
      useChatStore.subscribe((state, previous) => {
        if (state.importingHistory && !previous.importingHistory) {
          cancelVoice()
        }
      }),
    [cancelVoice]
  )

  // 移动端录音时用频谱替代输入框内容
  const recording = voice.status === 'recording'

  // 排队、上传中或上传失败的附件都留在输入框，全部上传成功后才能发送
  const canSend = !models.searchCheck && !importingHistory && !streaming && voice.status === 'idle' && draftReady

  const send = () => {
    if (
      useChatStore.getState().importingHistory ||
      useReader.getState().searchCheck ||
      voice.status !== 'idle' ||
      !prepareDraftMessage(getDraft(sessionId), useUploads.getState().tasks)
    ) {
      return
    }
    // 文本与上传完成态由提交动作读取最新快照，不使用上一次渲染的草稿。
    if (!ensureApiKey() || !sendMessage(sessionId)) {
      return
    }
    stopReadAloud()
    if (isMobile) {
      textareaRef.current?.blur()
    } else {
      textareaRef.current?.focus()
    }
  }

  return (
    <div
      className={clsx(styles.wrapper, sessionId === null ? styles.home : styles.session)}
      onClick={(event) => {
        if (event.target === event.currentTarget) {
          textareaRef.current?.focus({ preventScroll: true })
        }
      }}
    >
      {draft.page && <div className={styles.webAttachment}>
        <div><strong>{draft.page.title || t('attachedPage')}</strong><small>{draft.page.url}</small></div>
        <button type="button" aria-label={t('removePage')} onClick={()=>setDraftPage(sessionId)}>×</button>
      </div>}
      <DraftAttachments items={attachments} onRetry={retryFile} onRemove={removeFile} />
      <div className={styles.textareaWrapper}>
        <textarea
          ref={textareaRef}
          className={clsx(styles.textarea, recording && isMobile && styles.textareaHidden)}
          placeholder={editing ? t('imageRequest') : models.browserOn && !attachments.length ? t('browserRequest') : t('chatInputPlaceholderChat')}
          rows={2}
          // 移动端不自动聚焦，避免一打开就弹出键盘
          autoFocus={false}
          disabled={importingHistory}
          value={text}
          onChange={(event) => setText(event.target.value)}
          onMouseDown={(event) => {
            // 首次点击时手动聚焦，避免 Safari 把整个页面滚到输入框位置。
            if (isMobile && event.button === 0 && document.activeElement !== event.currentTarget) {
              event.preventDefault()
              event.currentTarget.focus({ preventScroll: true })
            }
          }}
          onKeyDown={(event) => {
            if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
              event.preventDefault()
              send()
            }
          }}
          onPaste={(event) => {
            const files = Array.from(event.clipboardData.files)
            if (files.length > 0) {
              event.preventDefault()
              acceptFiles(files)
            }
          }}
        />
        {recording && isMobile ? <Spectrum getAnalyser={voice.getAnalyser} /> : null}
        <div className={styles.mirror} aria-hidden>
          {`${text}\n`}
        </div>
      </div>
      {models.links && !editing && <div className={styles.webRow}>
        <button className={clsx(styles.toggle, models.linksOn && styles.selected)} aria-pressed={models.linksOn}
          onClick={() => useReader.setState({linksOn:!models.linksOn})}>{t('readerLinks')}</button>
      </div>}
      <div className={styles.functionRow}>
        {/* 深度思考 / 智能搜索开关，tooltip 在按钮上方 */}
        <div ref={togglesRef} className={styles.toggles}>
          {!editing && <button type="button"
            className={clsx(styles.toggle, styles.globe, (models.searchOn || models.searchCheck) && styles.selected)}
            aria-label={models.searchCheck ? t('readerChecking') : t('readerSearch')}
            title={t('readerSearch')} aria-pressed={!!models.searchCheck || models.searchOn} aria-busy={!!models.searchCheck}
            aria-disabled={!models.search && !models.probe}
            onClick={() => {
              if (models.search || models.probe) toggleSearch()
              else showToast(t('readerSearchUnavailable'))
            }}>
            <svg aria-hidden="true" width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9">
              <circle cx="12" cy="12" r="8.5"/><path d="M3.5 12h17M12 3.5c-3.7 4-3.7 13 0 17M12 3.5c3.7 4 3.7 13 0 17"/>
            </svg>
          </button>}
        </div>
        <div className={styles.right}>
          <span data-attachment-toggle="" style={{display:"inline-flex"}}><IconButton
            size="m"
            tone="primary"
            icon={<IconPaperclipOutline16 />}
            tooltip={t('uploadFile')}
            disabled={importingHistory}
            onClick={() => { textareaRef.current?.blur(); setAttachmentMenu(open => !open) }}
          /></span>
          <input
            ref={fileInputRef}
            type="file"
            id="reader-attachment"
            hidden
            accept={ACCEPT}
            onChange={(event) => {
              acceptFiles(Array.from(event.target.files ?? []), event.target.dataset.editImage === 'true')
              event.target.value = ''
            }}
          />
          {streaming && sessionId ? (
            <button
              type="button"
              className={styles.sendButton}
              aria-label={t('chatInputStopButtonTooltip')}
              onClick={() => {
                stopReadAloud()
                stopReply(sessionId)
              }}
            >
              <IconStopFill16 />
            </button>
          ) : (
            <button
              type="button"
              className={clsx(styles.sendButton, !canSend && styles.disabled)}
              aria-label={t('send')}
              aria-disabled={!canSend}
              onClick={send}
            >
              <IconSendOutline16 />
            </button>
          )}
        </div>
      </div>
      {attachmentMenu && <div id="reader-attachment-menu" className={styles.attachmentMenu}>
        {([
          ['camera', 'attachmentCamera', 'M3 7h4l2-3h6l2 3h4v13H3z M16 13a4 4 0 1 1-8 0 4 4 0 1 1 8 0'],
          ['photos', 'attachmentPhotos', 'M3 4h18v16H3z M3 17l5-5 4 4 4-6 5 6 M8 8h.01'],
          ['document', 'attachmentDocument', 'M5 3h9l5 5v13H5z M14 3v6h5 M8 13h8 M8 17h5'],
        ] as const).map(([kind, label, path]) => <button type="button" key={kind} onClick={() => {
          const input = fileInputRef.current
          setAttachmentMenu(false)
          if (!input) return
          input.dataset.editImage = 'false'
          input.accept = kind === 'document' ? DOCUMENT_ACCEPT : 'image/*'
          if (kind === 'camera') input.setAttribute('capture', 'environment')
          else input.removeAttribute('capture')
          input.click()
          input.removeAttribute('capture')
        }}>
          <svg aria-hidden="true" width="23" height="23" viewBox="0 0 24 24" fill="none" stroke="currentColor"
            strokeWidth="1.65" strokeLinejoin="round" strokeLinecap="round"><path d={path}/></svg>
          {t(label)}
        </button>)}
      </div>}
      {showBrowserNotice && <Modal title={t('noticeTitle')} className={styles.browserNotice} mainClassName={styles.noticeBody} onClose={() => setShowBrowserNotice(false)}
        footer={<>
          <Button variant="outlined" onClick={() => setShowBrowserNotice(false)}>{t('noticeLater')}</Button>
          <Button onClick={() => {
            localStorage.setItem(browserNoticeKey, 'accepted')
            setShowBrowserNotice(false)
            enableBrowser()
          }}>{t('noticeAccept')}</Button>
        </>}>
        <p><strong>{t('noticeFinance')}</strong>{t('noticeFinanceBody')}</p>
        <p><strong>{t('noticeIsolation')}</strong>{t('noticeIsolationBody')}</p>
        <p><strong>{t('noticeData')}</strong>{t('noticeDataBody')}</p>
        <p><strong>{t('noticeResults')}</strong>{t('noticeResultsBody')}</p>
      </Modal>}
      {dragging ? <DragMask /> : null}
    </div>
  )
}
