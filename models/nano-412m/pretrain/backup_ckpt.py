"""Copy the base-run checkpoint from the Modal volume to a private Hugging Face model repo (no copy on the phone)."""
import modal, os
app = modal.App("nano2-backup")
image = modal.Image.debian_slim(python_version="3.11").pip_install("huggingface_hub")
vol = modal.Volume.from_name("nano-ckpt", create_if_missing=False)
REPO = "haythamuwu/xenon-nano-v2-base-ckpt"

@app.function(image=image, volumes={"/ckpt": vol}, secrets=[modal.Secret.from_name("hf-backup")], timeout=3600)
def backup():
    from huggingface_hub import HfApi
    api = HfApi(token=os.environ["HF_TOKEN"])
    api.create_repo(REPO, repo_type="model", private=True, exist_ok=True)
    for name in ("step.txt", "last.pt"):
        api.upload_file(path_or_fileobj=f"/ckpt/{name}", path_in_repo=name, repo_id=REPO, repo_type="model", commit_message=f"base run checkpoint: {name}")
        print("uploaded", name, flush=True)
    print("DONE", REPO, flush=True)

@app.local_entrypoint()
def main():
    backup.remote()
