from pathlib import Path
from docx import Document
from pptx import Presentation
from pptx.util import Inches
from reportlab.pdfgen import canvas
out=Path(__file__).parent/'build/fixtures'
out.mkdir(parents=True, exist_ok=True)
for mark in ['A','B']:
    d=Document()
    d.add_heading(f'Craft Reader {mark}',0)
    d.add_paragraph(f'Document {mark}: text selection and read-only rendering. 中文排版测试：文件切换后内容应正确更新。')
    t=d.add_table(rows=3,cols=3); t.style='Table Grid'
    for i,row in enumerate(t.rows):
        for j,c in enumerate(row.cells): c.text=f'{mark} {i+1},{j+1}'
    d.add_page_break(); d.add_heading(f'Second page {mark}',1)
    d.add_paragraph('The quick brown fox jumps over the lazy dog. '*35)
    d.save(out/f'Craft-{mark}.docx')
    p=Presentation()
    for n in range(1,4):
        s=p.slides.add_slide(p.slide_layouts[1]); s.shapes.title.text=f'Deck {mark} — slide {n}'
        s.placeholders[1].text=f'Presentation {mark}\n中文幻灯片测试\nPage navigation and zoom'
    p.save(out/f'Craft-{mark}.pptx')
    c=canvas.Canvas(str(out/f'Craft-{mark}.pdf'))
    for n in range(1,4):
        c.setFont('Helvetica-Bold',26); c.drawString(50,770,f'PDF {mark} - page {n}')
        c.setFont('Helvetica',15)
        for i in range(12): c.drawString(50,720-i*30,f'Selectable text {mark}: line {i+1}. Zoom should redraw sharply.')
        c.setStrokeColorRGB(.1,.3,.8); c.rect(50,260,460,430); c.showPage()
    c.save()

