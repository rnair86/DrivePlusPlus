import sys
from playwright.sync_api import sync_playwright
with sync_playwright() as p:
    page = p.chromium.launch(channel='chrome', headless=True).new_page(color_scheme='light')
    page.goto('http://office.localhost:5174/sign-in')
    page.get_by_label('Email').focus()
    page.keyboard.press('Tab')
    color = "getComputedStyle(document.activeElement).outlineColor"
    print('at 0ms', page.evaluate(color))
    page.wait_for_timeout(500)
    print('at 500ms', page.evaluate(color))
    page.keyboard.press('Tab')
    page.wait_for_timeout(500)
    print(page.evaluate("document.activeElement.textContent"), page.evaluate(color), page.evaluate("getComputedStyle(document.activeElement).outlineWidth"))
    page.screenshot(path=sys.argv[1])
