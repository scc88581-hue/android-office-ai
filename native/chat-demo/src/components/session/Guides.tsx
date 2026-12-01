import { DOCUMENT_ACCEPT } from '../../services/attachments.js'
import { useTranslate } from '../../i18n/index.js'
import { useState } from 'react'
import { setDraftText } from '../../services/chat/drafts.js'
import { useReader } from '../../services/reader.js'
import styles from './Welcome.module.css'

function attach(images: boolean) {
  const input = document.querySelector<HTMLInputElement>('#reader-attachment')
  if (input) {input.dataset.editImage = String(images); input.removeAttribute('capture'); input.accept = images ? 'image/*' : DOCUMENT_ACCEPT; input.click()}
}
const suggestions = {
  "Web": [
    "webExample1",
    "webExample2",
    "webExample3",
    "webExample4"
  ],
  "guideExplore": [
    "exampleExplore1",
    "exampleExplore2",
    "exampleExplore3",
    "exampleExplore4",
    "exampleExplore5",
    "exampleExplore6"
  ],
  "guideEntertainment": [
    "exampleEntertainment1",
    "exampleEntertainment2",
    "exampleEntertainment3",
    "exampleEntertainment4",
    "exampleEntertainment5",
    "exampleEntertainment6",
    "exampleEntertainment7",
    "exampleEntertainment8"
  ],
  "guideCreativity": [
    "exampleCreativity1",
    "exampleCreativity2",
    "exampleCreativity3",
    "exampleCreativity4",
    "exampleCreativity5",
    "exampleCreativity6",
    "exampleCreativity7",
    "exampleCreativity8"
  ],
  "guideEducation": [
    "exampleEducation1",
    "exampleEducation2",
    "exampleEducation3",
    "exampleEducation4",
    "exampleEducation5",
    "exampleEducation6",
    "exampleEducation7",
    "exampleEducation8"
  ],
  "guideBusiness": [
    "exampleBusiness1",
    "exampleBusiness2",
    "exampleBusiness3",
    "exampleBusiness4",
    "exampleBusiness5",
    "exampleBusiness6",
    "exampleBusiness7",
    "exampleBusiness8"
  ],
  "guideHealth": [
    "exampleHealth1",
    "exampleHealth2",
    "exampleHealth3",
    "exampleHealth4",
    "exampleHealth5",
    "exampleHealth6",
    "exampleHealth7",
    "exampleHealth8"
  ],
  "guideOther": [
    "exampleOther1",
    "exampleOther2",
    "exampleOther3",
    "exampleOther4",
    "exampleOther5",
    "exampleOther6",
    "exampleOther7",
    "exampleOther8"
  ]
} as const
type Category = keyof typeof suggestions
export function Guides() {
  const [category,setCategory] = useState<Category>('guideExplore')
  const [offset,setOffset] = useState(0)
  const t = useTranslate()
  const cards = [
    { icon: 'M5 3h9l5 5v13H5z M14 3v6h5 M8.5 13h7 M8.5 16.5h5', title: t('guideFile'), detail: t('guideFileDetail'), run: () => attach(false) },
    { icon: 'M5 15.5 15.8 4.7a2.3 2.3 0 0 1 3.3 3.3L8.4 18.7 4 20z M13.8 6.7l3.3 3.3 M13 20h7', title: t('guidePolish'), detail: t('guidePolishDetail'),
      run: () => setDraftText(null, t('guidePolishPrompt')) },
    { icon: 'M3 6h11 M8.5 3v3 M12 6c-.7 4.8-3.8 8.3-8.5 10.6 M5.3 9.3c1.2 2.1 3.4 4.2 6 5.6 M12 21l4.5-11L21 21 M13.5 17.5h6', title: t('guideTranslate'), detail: t('guideTranslateDetail'),
      run: () => {
        const target = window.ReaderChat.targetLanguage()
        setDraftText(null, t('guideTranslatePrompt', {target}))
      } },
    { icon: 'M13 4H5a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h13a2 2 0 0 0 2-2v-7 M3.5 17l5.5-5 3.5 3 2.5-2 4.5 4 M18 2l1.1 3L22 6l-2.9 1.1L18 10l-1.1-2.9L14 6l2.9-1z', title: t('guideImage'), detail: t('guideImageDetail'), run: () => attach(true) },
  ]
  const pool = suggestions[category].map(key => t(key))
  function chooseSuggestion(text: string) {
    setDraftText(null, text)
    if (category === 'Web') window.dispatchEvent(new Event('reader-request-browser'))
    else useReader.setState({ browserOn: false })
  }
  return <section className={styles.guides}>
    <div className={styles.cards}>
      {cards.map(({ icon, title, detail, run }) => (
        <button key={title} onClick={() => { useReader.setState({ browserOn: false }); run() }}>
          <strong className={styles.cardHeading}>
            <svg aria-hidden="true" width="19" height="19" viewBox="0 0 24 24" fill="none"
              stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round">
              <path d={icon} />
            </svg>
            <span>{title}</span>
          </strong>
          <small>{detail}</small>
        </button>
      ))}
    </div>
    <div className={styles.guideTitle}>{t('guideSuggestions')}{category !== 'Web' && <button onClick={()=>setOffset((offset+4)%pool.length)}>{t('guideRefresh')}</button>}</div>
    <div className={styles.categories}>{(Object.keys(suggestions) as Category[]).filter(c => c !== 'Web').map(c=><button key={c} aria-pressed={c===category} onClick={()=>{setCategory(c);setOffset(0)}}>{t(c)}</button>)}</div>
    {Array.from({length:4},(_,i)=>{const q=pool[(i+offset)%pool.length];return <button key={q} className={styles.suggestion} onClick={()=>chooseSuggestion(q)}>{q}<span>›</span></button>})}
  </section>
}
