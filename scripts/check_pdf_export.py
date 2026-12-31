"""Checks the PDF files written by PdfAssemblerTest with other tools than the ones that wrote them.

Prototype of issue #90. Needs pymupdf, pypdf, pypdfium2 and numpy, in a virtual environment.
Usage: python -I check_pdf_export.py <folder with *_out.pdf> [folder for the images]
"""

import re
import sys
from pathlib import Path

import numpy
import pymupdf
import pypdf
import pypdfium2

PX_PER_MM = 8
PEN = (0xD0, 0x20, 0x20)
BLUE = (0x10, 0x40, 0xC0)
HIGHLIGHT = (0xFF, 0xF0, 0x80)  # half of FFE000 over white
URL = "https://example.org/androidnotes"
MM = 25.4 / 72


def near(image, color, tolerance=12):
    return (numpy.abs(image.astype(int) - numpy.array(color)) <= tolerance).all(axis=2)


def center(mask, width, x, y, radius):
    """The middle, in mm, of the marked pixels at most `radius` mm from (x, y)."""
    scale = mask.shape[1] / width  # PDFium rounds the size of the image up
    left, top = max(0, round((x - radius) * scale)), max(0, round((y - radius) * scale))
    part = mask[top : round((y + radius) * scale), left : round((x + radius) * scale)]
    rows, columns = numpy.nonzero(part)
    if not len(rows):
        return None
    return (
        (left + (columns.min() + columns.max() + 1) / 2) / scale,
        (top + (rows.min() + rows.max() + 1) / 2) / scale,
    )


def check(path, images):
    problems = []
    fitz = pymupdf.open(path)
    if fitz.is_repaired:
        problems.append("MuPDF had to repair the file")
    strict = pypdf.PdfReader(path, strict=True)
    if len(strict.pages) != len(fitz):
        problems.append("page count differs between the tools")
    pdfium = pypdfium2.PdfDocument(path)
    titles, worst, inked, links = {}, 0.0, 0, 0
    # Some fonts give their space as a no-break space.
    texts = [page.get_text().replace("\xa0", " ") for page in fitz]
    for number, text in enumerate(texts):
        found = re.search(r"Normal, page (\d+)", text)
        if found:
            titles.setdefault(int(found[1]), number)
    for number, page in enumerate(fitz):
        text = texts[number]
        where = f"page {number + 1} ({text.splitlines()[0] if text.strip() else 'handwritten'})"
        source = text.strip() != ""
        if source and "Scan" not in text and "quick brown fox" not in text:
            problems.append(f"{where}: text missing")

        unit = float(strict.pages[number].user_unit)
        width, height = (side * MM * unit for side in pdfium[number].get_size())
        image = (
            pdfium[number].render(scale=PX_PER_MM * MM * unit, may_draw_forms=True).to_numpy()
        )
        image = image[:, :, 2::-1] if image.shape[2] >= 3 else image
        if images and (number < 60):
            pdfium[number].render(scale=1.2 * unit).to_pil().save(
                images / f"{path.stem}_{number + 1:03}.png"
            )
        pen = near(image, PEN)
        if pen.any():
            inked += 1
            targets = [
                (15, 15),
                (width - 15, 15),
                (15, height - 15),
                (width - 25, height - 15),
                (width / 2, height / 2),
            ]
            for x, y in targets:
                ink = center(pen, width, x, y, 6)
                if ink is None:
                    problems.append(f"{where}: no ink around {x:.0f}, {y:.0f}")
                    continue
                error = max(abs(ink[0] - x), abs(ink[1] - y))
                worst = max(worst, error)
                if error > 0.15:
                    problems.append(f"{where}: ink {error:.2f} mm away at {x:.0f}, {y:.0f}")
                if source and "Scan" not in text:
                    cross = center((image.max(axis=2) < 90), width, x, y, 3.3)
                    if cross is None or max(abs(cross[0] - ink[0]), abs(cross[1] - ink[1])) > 0.2:
                        problems.append(f"{where}: ink not on the cross at {x:.0f}, {y:.0f}")
            band = image[round(35 * PX_PER_MM) : round(42 * PX_PER_MM)]
            # The paper of a scan is not white, so its highlighted color is another one.
            if "Scan" not in text and near(band, HIGHLIGHT, 3).sum() < 5000:
                problems.append(f"{where}: the highlighter is not half transparent")
            if near(band, BLUE, 3).sum() < 2000:
                problems.append(f"{where}: the pen is not over the highlighter")
        for link in page.get_links():
            links += 1
            if link["kind"] == pymupdf.LINK_URI:
                if link["uri"] != URL:
                    problems.append(f"{where}: link to {link['uri']}")
                continue
            # The text under the link says where it goes.
            label = page.get_text(clip=link["from"] + (-1, -1, 1, 1)).replace("\xa0", " ")
            wanted = 7 if "chapter" in label else 3
            if link["kind"] != pymupdf.LINK_GOTO or link["page"] != titles.get(wanted):
                problems.append(f"{where}: {label.strip()!r} goes to {link}, not {titles.get(wanted)}")
    size = path.stat().st_size / 1e6
    print(
        f"{path.parent.name}/{path.name}: {len(fitz)} pages, {size:.2f} MB, {inked} inked, "
        f"worst ink error {worst:.3f} mm, {links} links, {len(problems)} problems"
    )
    for problem in problems[:20]:
        print("   ", problem)
    return not problems


def main():
    folder = Path(sys.argv[1])
    images = Path(sys.argv[2]) if len(sys.argv) > 2 else None
    if images:
        images.mkdir(parents=True, exist_ok=True)
    results = [check(path, images) for path in sorted(folder.glob("*_out.pdf"))]
    sys.exit(0 if results and all(results) else 1)


if __name__ == "__main__":
    main()
