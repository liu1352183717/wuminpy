"""Virtual-screen smoke: fails during import; its error must survive process teardown."""

raise RuntimeError("VD_SMOKE_BOOM")
