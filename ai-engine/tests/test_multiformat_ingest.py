"""Unit tests for multi-format document extraction (MD, TXT, DOCX, EPUB) & zip-bomb guards."""

from __future__ import annotations

import io
import zipfile
from typing import Any

import pytest

from app.rag.extractor import (
    ExtractionError,
    extract_docx_to_markdown,
    extract_epub_to_markdown,
    extract_markdown_bytes,
)
from app.workers.worker_ingest import handle_ingest_job


def _build_minimal_docx() -> bytes:
    buf = io.BytesIO()
    doc_xml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body>
    <w:p>
      <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
      <w:r><w:t>Chuong 1: Xac suat co ban</w:t></w:r>
    </w:p>
    <w:p>
      <w:r><w:t>Khong gian mau la tap hop tat ca cac ket qua co the xay ra.</w:t></w:r>
    </w:p>
    <w:p>
      <w:pPr><w:pStyle w:val="Heading2"/></w:pPr>
      <w:r><w:t>1.1 Dinh ly Bayes</w:t></w:r>
    </w:p>
    <w:p>
      <w:r><w:t>P(A|B) = P(B|A) * P(A) / P(B).</w:t></w:r>
    </w:p>
    <w:tbl>
      <w:tr>
        <w:tc><w:p><w:r><w:t>Ky hieu</w:t></w:r></w:p></w:tc>
        <w:tc><w:p><w:r><w:t>Y nghia</w:t></w:r></w:p></w:tc>
      </w:tr>
    </w:tbl>
  </w:body>
</w:document>"""
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("word/document.xml", doc_xml)
    return buf.getvalue()


def _build_minimal_epub() -> bytes:
    buf = io.BytesIO()
    container_xml = """<?xml version="1.0"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>"""
    opf_xml = """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:title>Nhap mon Thuat toan</dc:title>
  </metadata>
  <manifest>
    <item id="ch1" href="chap1.xhtml" media-type="application/xhtml+xml"/>
    <item id="ch2" href="chap2.xhtml" media-type="application/xhtml+xml"/>
  </manifest>
  <spine>
    <itemref idref="ch1"/>
    <itemref idref="ch2"/>
  </spine>
</package>"""
    ch1 = "<html><body><h1>Chuong 1: Do phuc tap</h1><p>Ky hieu Big-O mo ta toc do tang truong.</p></body></html>"
    ch2 = "<html><body><h1>Chuong 2: Cay nhi phan</h1><p>Moi nut co toi da hai nut con.</p></body></html>"
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("META-INF/container.xml", container_xml)
        zf.writestr("OEBPS/content.opf", opf_xml)
        zf.writestr("OEBPS/chap1.xhtml", ch1)
        zf.writestr("OEBPS/chap2.xhtml", ch2)
    return buf.getvalue()


def test_extract_markdown_bytes_strips_bom_and_nul():
    raw = "\ufeff# Chapter 1\n\nHello\x00 world.".encode("utf-8")
    out = extract_markdown_bytes(raw)
    assert out == "# Chapter 1\n\nHello world."
    with pytest.raises(ExtractionError) as exc:
        extract_markdown_bytes(b"   \x00  ")
    assert exc.value.code == "SOURCE_EMPTY"


def test_extract_docx_to_markdown_preserves_headings_and_tables():
    md = extract_docx_to_markdown(_build_minimal_docx())
    assert "# Chuong 1: Xac suat co ban" in md
    assert "## 1.1 Dinh ly Bayes" in md
    assert "Ky hieu | Y nghia" in md


def test_extract_epub_to_markdown_extracts_spine_and_title():
    md, title = extract_epub_to_markdown(_build_minimal_epub())
    assert title == "Nhap mon Thuat toan"
    assert "<!-- page: 1 -->" in md
    assert "# Chuong 1: Do phuc tap" in md
    assert "<!-- page: 2 -->" in md
    assert "# Chuong 2: Cay nhi phan" in md


def test_zip_bomb_entry_count_rejected():
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        for i in range(505):
            zf.writestr(f"f{i}.txt", "x")
    with pytest.raises(ExtractionError) as exc:
        extract_docx_to_markdown(buf.getvalue())
    assert exc.value.code == "ARCHIVE_TOO_MANY_ENTRIES"


class _FakeStorage:
    def __init__(self, mapping: dict[str, bytes]) -> None:
        self._mapping = mapping

    async def get_bytes(self, key: str) -> bytes:
        return self._mapping[key]


class _FakeRepo:
    async def replace_document_chunks(self, session: Any, **kwargs: Any) -> int:
        return len(kwargs["chunks"])


class _FakeCallback:
    def __init__(self) -> None:
        self.payloads: list[dict[str, Any]] = []

    async def post_callback(self, path: str, payload: dict[str, Any], *, correlation_id: str) -> None:
        self.payloads.append(payload)


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("source_kind", "key", "payload_bytes", "expected_pipeline"),
    [
        (
            "markdown_s3",
            "sources/s1/d1.md",
            b"# Phan 1: Ham so\n\nGioi thieu ve ham so lien tuc.\n\n# Phan 2: Dao ham\n\nQuy tac tinh dao ham.",
            "md-upload-v1",
        ),
        ("docx_s3", "sources/s2/d2.docx", _build_minimal_docx(), "docx-v1"),
        ("epub_s3", "sources/s3/d3.epub", _build_minimal_epub(), "epub-v1"),
    ],
)
async def test_worker_ingest_multiformat(
    source_kind: str, key: str, payload_bytes: bytes, expected_pipeline: str
):
    cb = _FakeCallback()
    result = await handle_ingest_job(
        {
            "sourceId": "src_test",
            "documentId": "doc_test",
            "idempotencyKey": f"ing_{source_kind}",
            "ownerId": "usr_test",
            "sourceTitle": "Tai lieu test",
            "sourceKind": source_kind,
            "storageKey": key,
        },
        db=object(),  # type: ignore[arg-type]
        rag_repo=_FakeRepo(),  # type: ignore[arg-type]
        callback_client=cb,  # type: ignore[arg-type]
        storage=_FakeStorage({key: payload_bytes}),
    )
    assert result["status"] == "ready"
    assert result["pipelineVersion"] == expected_pipeline
    assert result["chunkCount"] >= 1
    assert len(result["brief"]["sections"]) >= 2
    assert len(cb.payloads) == 1
