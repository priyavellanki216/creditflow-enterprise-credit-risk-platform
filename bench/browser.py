"""Optional Playwright check. Run against disposable Compose data on policy v1."""
from pathlib import Path
import secrets, os
from playwright.sync_api import sync_playwright

out = Path(os.environ.get("SCREENSHOT_DIR", Path(__file__).parent / "local"))
out.mkdir(exist_ok=True,parents=True)
with sync_playwright() as driver:
    browser = driver.chromium.launch(executable_path=os.getenv("CHROMIUM_PATH"),args=os.getenv("CHROMIUM_ARGS","").split())
    page = browser.new_page(viewport={"width": 1340, "height": 940})
    page.goto("http://127.0.0.1:8088")
    page.locator("input").first.fill("demo_" + secrets.token_hex(4))
    page.locator("input").last.fill(secrets.token_hex(16))

    def click(text):
        page.get_by_text(text, exact=True).first.click()

    click("Register officer")
    page.get_by_text("Overview", exact=True).first.wait_for()
    for income, expected in [(1800,"REJECTED"), (8000,"APPROVED"), (5000,"MANUAL_REVIEW"),
                             (9500,"APPROVED"), (5100,"MANUAL_REVIEW")]:
        click("＋ New application")
        for i, number in enumerate([income, 950, 100, 24000, 24]):
            page.locator("input").nth(i).fill(str(number))
        click("Submit for evaluation")
        page.get_by_text("Activity").wait_for()
        page.locator("article").first.wait_for(timeout=30000)
        print("Checking",expected,flush=True)
        assert expected in page.locator("article").first.inner_text()
    page.screenshot(path=str(out / "decision.png"), full_page=True)
    click("Overview")
    page.get_by_text("View →").first.wait_for()
    page.screenshot(path=str(out / "overview.png"), full_page=True)
    browser.close()
