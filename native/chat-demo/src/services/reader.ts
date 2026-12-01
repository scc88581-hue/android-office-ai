import { translate } from '../i18n/index.js'
import { showToast } from '../components/base/toastState.js'
import { create } from 'zustand'
import { loadFile, saveFiles, saveSession, loadSession } from './chat/db.js'
import type { BrowserPage, Session, Message } from './chat/types.js'
import type { MessageStreamEvent, MessageParam } from './api/types.js'

declare global {
  interface Window {
    readerBatchUpdated?: (id:string,session:string,json:string) => void
    readerIndexedFileReady?: (json:string) => void
    ReaderChat: {
      openWebLink(url: string): void
      previewAttachment(name: string, mime: string, data: string): void
      openDocument(id: string): void
      reviewFilePlan(id:string, session:string): void
      fileOperationResult(id:string, session:string, action:string): void
      reviewDuplicates(id:string, session:string): void
      indexedFile(id: string, session: string, attach: boolean): void
      openCitation(source: string, passage: number): void
      configuration(): string
      appLanguage(): string
      targetLanguage(): string
      checkSearch(id: string): void
      cancelSearchCheck(): void
      requireAiAccess(): boolean
      send(id: string, payload: string): void
      cancel(id: string): void
      history(): string
      saveImage(data: string, mime: string): void
    }
    readerChatEvent(id: string, event: NativeEvent): void
    refreshReaderModels(): void
    readerSearchChecked(id: string, error: string): void
    attachBrowserPage(json: string): boolean
    readerBack(edge: boolean): boolean
  }
}

type NativeEvent = {type: 'status' | 'partial' | 'done' | 'error' | 'image' | 'document' | 'files' | 'duplicates' | 'batch'; value: string; mime?: string}
type Model = {hosted?:boolean; probe?:boolean; model: string; image: string; search: boolean; links: boolean; identity: string}
const config = (): Model => {
  try { return JSON.parse(window.ReaderChat.configuration()) }
  catch { return {model:'',image:'',identity:'',search:false,links:false} }
}
export const useReader = create(() => ({...config(), browserOn:false, searchCheck:"", searchOn: false, linksOn: false}))
export const toggleSearch = () => {
  const {searchOn, searchCheck} = useReader.getState()
  if (searchOn || searchCheck) {
    useReader.setState({searchOn:false, searchCheck:''})
    if (searchCheck) window.ReaderChat.cancelSearchCheck()
    return
  }
  const id = crypto.randomUUID()
  useReader.setState({searchCheck:id})
  window.ReaderChat.checkSearch(id)
}
window.readerSearchChecked = (id, error) => {
  if (useReader.getState().searchCheck !== id) return
  window.refreshReaderModels()
  if (useReader.getState().searchCheck !== id) return
  useReader.setState({searchCheck:'', searchOn:!error})
  if (error) showToast(error)
}
window.refreshReaderModels = () => {
  const next = config()
  if (next.identity !== useReader.getState().identity) {
    if (useReader.getState().searchCheck) window.ReaderChat.cancelSearchCheck()
    useReader.setState({...next, browserOn:false, searchOn:false, linksOn:false, searchCheck:''})
  } else useReader.setState(next)
}

export const resultId = (text: string) => /^!\[修图结果\]\(reader-image:([a-z0-9-]+)\)$/.exec(text)?.[1]
export const documentId = (text: string) => /\]\(reader-document:([a-z0-9-]+)\)/.exec(text)?.[1]
const subscribers = new Map<string,(event: NativeEvent) => void>()
window.readerChatEvent = (id, event) => subscribers.get(id)?.(event)
export const encodeBlob = (blob: Blob): Promise<string> => new Promise((resolve,reject) => {
  const reader = new FileReader()
  reader.onload = () => resolve(String(reader.result).split(',')[1])
  reader.onerror = () => reject(new Error('读取附件失败'))
  reader.readAsDataURL(blob)
})

export async function* nativeStream(sessionId: string, messages: MessageParam[], files: Map<string, File>, signal: AbortSignal, question: string, page: BrowserPage | undefined, filenames: Map<string,string>, status: (text:string) => void, attachmentHistory: Message[] = []): AsyncGenerator<MessageStreamEvent> {
  const model = useReader.getState()
  const history = []
  const editFiles = new Set(attachmentHistory.flatMap(msg => msg.role === 'user' ? msg.files.filter(f => f.editImage).map(f => f.serverId ?? f.id) : []))
  let editImage = false
  let attachment: File | Blob | undefined
  let filename = ''
  let previousImage = ''
  let previousDocument = ''
  let fileSelectionPending = false
  // Attachment continuity follows the visible branch, even when its first request failed.
  // Failed question text still stays out of the model conversation context.
  const attachmentMessages: MessageParam[] = attachmentHistory.length ? attachmentHistory.map(msg => msg.role === 'user'
    ? {role:'user', content:msg.files.map(f => ({type:f.isImage ? 'image' as const : 'document' as const, source:{type:'file' as const,file_id:f.serverId ?? f.id}}))}
    : {role:'assistant', content:msg.blocks.flatMap(b => b.type === 'text' ? [{type:'text' as const,text:b.text}] : [])}) : messages
  for (const msg of attachmentMessages) {
    if (msg.role === 'latest_reminder') continue
    const parts = typeof msg.content === 'string' ? [{type:'text' as const,text:msg.content}] : msg.content
    const text = parts.flatMap(p => p.type === 'text' ? [p.text] : []).join('\n')
    if (msg.role === 'assistant') {
      if (/\]\(reader-indexed:[a-z0-9-]+/.test(text)) {
        // Search results are candidates, not authorization to edit the previous attachment.
        attachment = undefined; previousImage = ''; previousDocument = ''; fileSelectionPending = true
      } else { previousImage = resultId(text) || ''; previousDocument = documentId(text) || previousDocument }
    }
    for (const p of parts) {
      if (p.type !== 'image' && p.type !== 'document') continue
      const key = p.source.file_id
      const file = files.get(key) || await loadFile(key)
      if (file) { editImage = editFiles.has(key); attachment = file; filename = file instanceof File ? file.name : filenames.get(key) || '附件'; previousImage = ''; previousDocument = ''; fileSelectionPending = false }
    }
  }
  for (const msg of messages) {
    if (msg.role === 'latest_reminder') continue
    const text = typeof msg.content === 'string' ? msg.content : msg.content.flatMap(p => p.type === 'text' ? [p.text] : []).join('\n')
    history.push({role:msg.role,text})
  }
  if (previousImage) {
    attachment = await loadFile(previousImage)
    filename = '修图结果'
  }
  if (previousDocument) attachment = undefined
  const file = attachment && {name:filename,mime:attachment.type,data:await encodeBlob(attachment)}
  signal.throwIfAborted()
  const id = crypto.randomUUID()
  const queue: NativeEvent[] = []
  let wake: (() => void) | undefined
  subscribers.set(id, event => {queue.push(event); wake?.()})
  const abort = () => { window.ReaderChat.cancel(id); wake?.() }
  signal.addEventListener('abort',abort)
  try {
    if (model.browserOn) useReader.setState({ browserOn: false })
    window.ReaderChat.send(id, JSON.stringify({sessionId,history,file,editImage:editImage || !!previousImage,fileSelectionPending,documentId:previousDocument,pageUrl:page?.url,pageTitle:page?.title,pageText:page?.text,browser:model.browserOn && !file,question,search:model.search && model.searchOn,links:model.links && model.linksOn}))
    yield {type:'content_block_start',index:0,content_block:{type:'text',text:''}}
    let displayed = ''
    while (true) {
      signal.throwIfAborted()
      if (!queue.length) { await new Promise<void>(resolve => {wake = resolve}); continue }
      const event = queue.shift()!
      if (event.type === 'status') { status(event.value); continue }
      if (event.type === 'error') throw new Error(event.value)
      let text = event.value
      if (event.type === 'batch') {
        const plan=JSON.parse(text) as {id:string;session:string;label:string}
        if (!/^[a-z0-9-]+$/.test(plan.id)) throw new Error('Invalid plan ID')
        text='['+plan.label.replace(/[\[\]\\\r\n]/g,'_')+'](reader-batch:'+plan.id+' "'+plan.session+'")'
      }
      if (event.type === 'duplicates') {
        const report=JSON.parse(text) as {id:string;session:string;groups:number;checked:number;skipped:number}
        if (!/^[a-z0-9-]+$/.test(report.id)) throw new Error('Invalid report ID')
        text='['+translate('duplicateReview')+' · '+report.groups+'](reader-duplicates:'+report.id+' "'+report.session+'")'
      }
      if (event.type === 'files') {
        const found = JSON.parse(text).items as {id:string;name:string;folder:string;bytes:number;modified:number;attachable:boolean}[]
        text = found.length ? translate('indexedFilesFound') + '\n\n' + found.map(row => {
          if (!/^[a-z0-9-]+$/.test(row.id)) throw new Error('Invalid file ID')
          const name = row.name.replace(/[\[\]\\\r\n]/g, '_')
          return '['+name+'](reader-indexed:'+row.id+' "'+encodeURIComponent(JSON.stringify({...row,session:sessionId}))+'")'
        }).join('\n\n') + (found.length === 30 ? '\n\n'+translate('indexedFilesLimit') : '') : translate('indexedFilesEmpty')
      }
      if (event.type === 'document') {
        const file = JSON.parse(text) as {id:string;name:string;bytes:number}
        if (!/^[a-z0-9-]+$/.test(file.id)) throw new Error('Invalid document ID')
        const safeName = file.name.replace(/[\[\]\\\r\n]/g, '_')
        text = '['+safeName+'](reader-document:'+file.id+')'
      }
      if (event.type === 'image') {
        const imageId = crypto.randomUUID()
        const bytes = Uint8Array.from(atob(text), ch => ch.charCodeAt(0))
        await saveFiles([{id:imageId,blob:new Blob([bytes],{type:event.mime})}])
        text = '![修图结果](reader-image:'+imageId+')'
      }
      if (text.startsWith(displayed) && text.length > displayed.length) {
        yield {type:'content_block_delta',index:0,delta:{type:'text_delta',text:text.slice(displayed.length)}}
        displayed = text
      }
      if (event.type !== 'partial') break
    }
    yield {type:'content_block_stop',index:0}
    yield {type:'message_delta',delta:{stop_reason:'end_turn',stop_sequence:null}}
    yield {type:'message_stop'}
  } finally {signal.removeEventListener('abort',abort); subscribers.delete(id)}
}

// Copy legacy sessions once. A retry after interruption skips sessions already imported.
export async function importLegacy() {
  if (localStorage.getItem('native-history-v1')) return
  const sessions: Session[] = JSON.parse(window.ReaderChat.history())
  for (const session of sessions as (Session & {legacyDocument?:string})[]) {
    if (await loadSession(session.id)) continue
    const first = session.messages.find(message => message.role === 'user')
    if (first?.role === 'user' && session.legacyDocument) {
      const file = new File([session.legacyDocument], '原会话附件.txt', {type:'text/plain'})
      const id = crypto.randomUUID()
      first.files.push({id,serverId:id,name:file.name,mimeType:file.type,isImage:false,size:file.size})
      delete session.legacyDocument
      await saveSession(session,[{id,blob:file}])
    } else await saveSession(session)
  }
  localStorage.setItem('native-history-v1','1')
}
