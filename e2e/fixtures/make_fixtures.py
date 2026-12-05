"""Makes the small teaching files the AI journey uploads (run: python3 make_fixtures.py). Written by us for the tests."""
import io
from reportlab.lib.pagesizes import A4
from reportlab.pdfgen import canvas
from pypdf import PdfReader, PdfWriter

CHAPTERS = [
    ("Chapter 1 Photosynthesis", [
        "Green plants make their own food by a process called photosynthesis.",
        "Photosynthesis takes place inside the chloroplasts of leaf cells.",
        "The green pigment that absorbs light energy is called chlorophyll.",
        "Carbon dioxide enters the leaf through tiny pores called stomata.",
        "Water travels from the roots to the leaves through the xylem.",
        "The sugar made in the leaf is changed into starch for storage.",
    ]),
    ("Chapter 2 Respiration", [
        "Respiration releases energy from glucose in every living cell.",
        "Aerobic respiration takes place inside the mitochondria.",
        "Without enough oxygen, muscle cells produce lactic acid.",
        "Yeast cells carry out anaerobic respiration and produce ethanol.",
    ]),
]

buf = io.BytesIO()
c = canvas.Canvas(buf, pagesize=A4)
for title, lines in CHAPTERS:
    y = 780
    c.setFont("Helvetica-Bold", 16)
    c.drawString(60, y, title)
    c.setFont("Helvetica", 12)
    for line in lines:
        y -= 28
        c.drawString(60, y, line)
    c.showPage()
c.save()

reader = PdfReader(io.BytesIO(buf.getvalue()))
writer = PdfWriter()
for page in reader.pages:
    writer.add_page(page)
for i, (title, _) in enumerate(CHAPTERS):
    writer.add_outline_item(title, i)
writer.add_metadata({"/Title": "E2E Biology Notes"})
with open("biology-notes.pdf", "wb") as f:
    writer.write(f)
print("biology-notes.pdf written")

# A plain drawing of a plant cell to put letters on (no letters or names drawn on it).
from PIL import Image, ImageDraw
img = Image.new("RGB", (640, 420), "white")
d = ImageDraw.Draw(img)
d.rounded_rectangle((40, 40, 600, 380), radius=30, outline=(60, 120, 60), width=10)  # wall
d.rounded_rectangle((60, 60, 580, 360), radius=24, outline=(120, 170, 120), width=3)  # membrane
d.ellipse((250, 160, 390, 280), fill=(170, 150, 210), outline=(90, 70, 140), width=4)  # nucleus
for x, y in [(420, 100), (470, 140), (150, 110)]:
    d.ellipse((x, y, x + 70, y + 35), fill=(90, 170, 80), outline=(40, 110, 40), width=3)  # chloroplasts
d.rounded_rectangle((120, 260, 330, 340), radius=30, fill=(200, 225, 245), outline=(110, 150, 190), width=3)  # vacuole
img.save("leaf-cell.png", optimize=True)
print("leaf-cell.png written")
