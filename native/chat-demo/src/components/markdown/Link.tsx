import { Button } from '../base/Button.js'
import { useChatStore } from '../../services/chat/store.js'
import { useTranslate } from '../../i18n/index.js'
import { useFileUrl } from '../messages/MessageFile.js'
import { loadFile } from '../../services/chat/db.js'
import { openInBrowser } from "../../services/browserLink.js"
import { encodeBlob } from '../../services/reader.js'
import type { Image, Link as LinkNode } from 'mdast'
import { memo, type ReactNode } from 'react'

const sanitizeUrl = (url: string) => {
  // 如果URL没有协议，添加默认的https协议
  if (url && !url.match(/^[a-zA-Z]+:\/\//) && !url.startsWith('mailto:')) {
    url = `https://${url}`
  }

  try {
    const parsedUrl = new URL(url)
    if (['http:', 'https:', 'mailto:'].includes(parsedUrl.protocol)) {
      return parsedUrl.toString()
    }
    return undefined
  } catch {
    return undefined
  }
}

export const Link = memo(function Link({
  node,
  children,
}: {
  node: LinkNode
  children: ReactNode
}) {
  const plan = /^reader-batch:([a-z0-9-]+)$/.exec(node.url)?.[1]
  if (plan) return <BatchCard id={plan} session={node.title ?? ''}>{children}</BatchCard>
  const result = /^reader-result:([a-z0-9-]+)$/.exec(node.url)?.[1]
  if (result) return <FileResultCard id={result} session={node.title ?? ''}>{children}</FileResultCard>
  const duplicate = /^reader-duplicates:([a-z0-9-]+)$/.exec(node.url)?.[1]
  if (duplicate) return <DuplicateCard id={duplicate} session={node.title ?? ''}>{children}</DuplicateCard>
  const indexed = /^reader-indexed:([a-z0-9-]+)$/.exec(node.url)?.[1]
  if (indexed) return <IndexedFileCard id={indexed} title={node.title} />
  const citation = /^reader-source:([a-z0-9-]+):(\d+)$/.exec(node.url)
  if (citation) return <button type="button" onClick={() => window.ReaderChat.openCitation(citation[1], Number(citation[2]))}
    style={{display:'inline-flex',padding:'1px 7px',margin:'0 3px',border:'1px solid var(--dsw-alias-border-l1)',borderRadius:7,background:'var(--dsw-alias-bg-secondary)',color:'var(--dsw-alias-brand-text)',fontSize:'.85em',verticalAlign:'baseline',cursor:'pointer'}}>{children}</button>
  const document = /^reader-document:([a-z0-9-]+)$/.exec(node.url)?.[1]
  if (document) return <button type="button" onClick={() => window.ReaderChat.openDocument(document)}
    style={{display:'flex',alignItems:'center',gap:12,width:'100%',padding:'14px 16px',margin:'8px 0',border:'1px solid var(--dsw-alias-border-l1)',borderRadius:12,background:'var(--dsw-alias-bg-secondary)',color:'inherit',textAlign:'left',cursor:'pointer'}}>
    <svg width="28" height="32" viewBox="0 0 24 28" fill="none" stroke="currentColor" strokeWidth="1.5" aria-hidden="true"><path d="M4 1h11l5 5v21H4zM15 1v6h5M8 12h8M8 16h8M8 20h5"/></svg>
    <span style={{flex:1,overflowWrap:'anywhere'}}>{children}<small style={{display:'block',opacity:.65,marginTop:3}}>Word · DOCX</small></span>
    <span aria-hidden="true">›</span>
  </button>
  // 页内锚点显示链接文字。
  if (node.url.startsWith('#')) {
    return children
  }

  // 邮件地址显示链接文字。
  if (node.url.startsWith('mailto:')) {
    return children
  }

  // URL 解析失败时 href 为空，链接文字仍可显示。
  const href = sanitizeUrl(node.url)

  return (
    <a onClick={openInBrowser} href={href} title={node.title || undefined} target="_blank" rel="noreferrer">
      {children}
    </a>
  )
})

/** Markdown 图片显示为指向图片地址的链接 */
export function ImageAsLink({ node }: { node: Image }) {
  const id = /^reader-image:([a-z0-9-]+)$/.exec(node.url)?.[1]
  if (id) return <ResultImage id={id}/>
  const url = sanitizeUrl(node.url)
  return (
    <a onClick={openInBrowser} href={url} title={node.title ?? ''} target="_blank" rel="noreferrer">
      {url}
    </a>
  )
}

function ResultImage({id}:{id:string}) {
  const t = useTranslate()
  const url = useFileUrl(id)
  return url ? <span><button type="button" style={{padding:0,border:0,background:'transparent'}} onClick={async()=>{
    const blob=await loadFile(id)
    if(blob) window.ReaderChat.previewAttachment(t('editResult') + (blob.type === 'image/png' ? '.png' : '.jpg'), blob.type, await encodeBlob(blob))
  }}><img style={{maxWidth:'100%',maxHeight:'50vh'}} src={url} alt={t('editResult')}/></button><br/>
    <button onClick={async()=>{const blob=await loadFile(id);if(blob) window.ReaderChat.saveImage(await encodeBlob(blob),blob.type)}}>{t('saveImage')}</button></span> : null
}

function IndexedFileCard({id,title}:{id:string;title?:string|null}) {
  const t=useTranslate()
  const active=useChatStore(s=>s.activeId)
  const busy=useChatStore(s=>active ? !!s.streaming[active] : false)
  let file:{name:string;folder:string;bytes:number;modified:number;attachable:boolean;session:string}
  try { file=JSON.parse(decodeURIComponent(title ?? '')) } catch { return null }
  const available=!!active && active===file.session
  const size=file.bytes>=1048576 ? (file.bytes/1048576).toFixed(1)+' MB' : Math.ceil(file.bytes/1024)+' KB'
  return <span style={{display:'flex',flexDirection:'column',gap:8,padding:14,margin:'8px 0',border:'1px solid var(--dsw-alias-border-l1)',borderRadius:12,background:'var(--dsw-alias-bg-secondary)',color:'inherit'}}>
    <button type="button" disabled={!available} onClick={()=>window.ReaderChat.indexedFile(id,active!,false)} style={{textAlign:'left',color:'inherit',background:'none',border:0,padding:0,cursor:'pointer',overflowWrap:'anywhere'}}>
      <strong>{file.name}</strong><small style={{display:'block',opacity:.7,marginTop:6}}>{file.folder} · {size}<br/>{new Date(file.modified).toLocaleString()}</small>
    </button>
    <span style={{display:'flex',gap:12,justifyContent:'flex-end'}}>
      <Button size="s" variant="outlined" disabled={!available} onClick={()=>window.ReaderChat.indexedFile(id,active!,false)}>{t('indexedFileOpen')}</Button>
      <Button size="s" disabled={!available || busy || !file.attachable} onClick={()=>window.ReaderChat.indexedFile(id,active!,true)}>{t('indexedFileUse')}</Button>
    </span>
    {!file.attachable && <small style={{opacity:.65}}>{t('indexedFilePreviewOnly')}</small>}
  </span>
}

function DuplicateCard({id,session,children}:{id:string;session:string;children:ReactNode}) {
  const active=useChatStore(s=>s.activeId)
  return <Button variant="outlined" disabled={active!==session} onClick={()=>window.ReaderChat.reviewDuplicates(id,session)}>{children}</Button>
}

function BatchCard({id,session,children}:{id:string;session:string;children:ReactNode}) {
  const active=useChatStore(s=>s.activeId)
  return <Button variant="outlined" disabled={active!==session} onClick={()=>window.ReaderChat.reviewFilePlan(id,session)}>{children}</Button>
}
function FileResultCard({id,session,children}:{id:string;session:string;children:ReactNode}) {
  const active=useChatStore(s=>s.activeId)
  const t=useTranslate()
  return <span style={{display:'flex',flexDirection:'column',gap:10,padding:14,margin:'8px 0',border:'1px solid var(--dsw-alias-border-l1)',borderRadius:12,background:'var(--dsw-alias-bg-secondary)',color:'inherit'}}>
    <button disabled={active!==session} onClick={()=>window.ReaderChat.fileOperationResult(id,session,'open')} style={{textAlign:'left',color:'inherit',background:'none',border:0,overflowWrap:'anywhere'}}>{children}</button>
    <span style={{display:'flex',gap:8,justifyContent:'flex-end'}}>
      <Button size="s" variant="outlined" disabled={active!==session} onClick={()=>window.ReaderChat.fileOperationResult(id,session,'save')}>{t('batchSave')}</Button>
      <Button size="s" disabled={active!==session} onClick={()=>window.ReaderChat.fileOperationResult(id,session,'open')}>{t('indexedFileOpen')}</Button>
    </span>
  </span>
}
