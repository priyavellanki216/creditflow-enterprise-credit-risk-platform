"""Optional Playwright check. Run against disposable Compose data on policy v1."""
from pathlib import Path
import secrets, os, subprocess, time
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
    # Optional elevated fixture for an isolated test stack only.
    # Promote a fresh second account, never an existing operator.
    fixture = os.environ.get("CREDITFLOW_TEST_FIXTURE")
    if fixture in ("compose", "local"):
        click("Sign out")
        name = "fixture_" + secrets.token_hex(8)
        password = secrets.token_hex(18)
        def enter():
            page.locator("input").first.fill(name)
            page.locator("input").last.fill(password)

        enter()
        click("Register officer")
        page.get_by_text("Overview", exact=True).first.wait_for()
        click("Sign out")
        page.get_by_text("Register officer", exact=True).wait_for()
        cli = (["docker", "compose", "exec", "-T", "postgres", "psql", "-U", "credit"]
               if fixture == "compose" else ["psql", "-h", "127.0.0.1"])
        # The shared gateway allows 10 auth requests/minute with a burst of 5.
        # Smoke and registration can consume all six initial requests.
        for role in ("REVIEWER", "ADMIN"):
            time.sleep(6.2)
            statement = f"update users set role='{role}' where username='{name}' returning username"
            actual = subprocess.check_output(
                cli + ["-XAtq", "-v", "ON_ERROR_STOP=1", "-d", "credit", "-c", statement],
                text=True).strip()
            assert actual == name
            enter()
            click("Sign in")
            page.get_by_text("Overview", exact=True).first.wait_for()
            if role == "REVIEWER":
                click("Manual review")
                page.get_by_role("heading", name="Manual review", exact=True).wait_for()
                click("View →")
                click("Approve")
                page.locator("article").first.get_by_text("APPROVED", exact=True).wait_for()
                assert page.locator("article").count() == 2
                assert "MANUAL_REVIEW" in page.locator("article").last.inner_text()
                page.screenshot(path=str(out / "review.png"), full_page=True)
                print("Manual approval preserved the original decision", flush=True)
                click("Sign out")
                page.get_by_text("Register officer", exact=True).wait_for()
            else:
                click("Policy")
                page.locator("input").first.fill("2100")
                click("Publish version")
                page.locator("section p").filter(has_text="v2").first.wait_for()
                assert "2,100" in page.locator("section p").first.inner_text()
                page.screenshot(path=str(out / "policy.png"), full_page=True)
                print("Admin published policy v2", flush=True)
    browser.close()
