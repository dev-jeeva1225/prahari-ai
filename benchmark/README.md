# Check Prahari's masking without the server

The masking code the gateway uses, run on its own: no PostgreSQL, API key, model or network.

## Mask any text

With Docker:

```bash
docker build -f benchmark/Dockerfile -t prahari-mask .
echo "My PAN is ABCPE1234F and my password is Rain@2020" | docker run --rm -i --network none prahari-mask
# My PAN is [PAN_1] and my password is [SECRET_1]
```

One file in, one file out (UTF-8 text). Put `in.txt` in a folder named `io`:

```bash
docker run --rm --network none -v "$PWD/io:/data" prahari-mask --input /data/in.txt --output /data/out.txt
```

`prahari-mask /data/in.txt /data/out.txt` does the same. A failure exits with a non-zero code and writes no output file. `benchmark/test-image.sh` checks these calls, also with files that belong to another user.

A container cannot open host paths that are not mounted. If a runner puts the full host paths of the two files into the command, let the host shell open them. This needs no mount, and the output file does not have to exist:

```bash
sh -c 'docker run --rm -i --network none prahari-mask < "$1" > "$2"' sh {input} {output}
```

The runner replaces `{input}` and `{output}`; the harness's `--command` option does this. A failure exits with a non-zero code but can leave an empty output file.

The container runs as root so that it can open files owned by any user of the host. To have the output belong to you, add `--user "$(id -u):$(id -g)"`.

The build downloads the benchmark harness from GitHub. To build the masking part alone, add `--target mask`.

With a Java 21 JDK, and nothing else:

```bash
echo "My PAN is ABCPE1234F and my password is Rain@2020" | benchmark/mask --summary
```

Options: `--types STANDARD,SECRET` (the default), `--deny "Project Orion"`, `--input FILE`, `--output FILE`, `--summary`.

## Run the Drawerrr benchmark

The image contains the [harness](https://github.com/drawerrr-challenge/eval-harness-core) and the [public cases](https://github.com/drawerrr-challenge/eval-data-leakage), pinned by commit:

```bash
docker run --rm --network none prahari-mask benchmark
```

Other cases, such as a private set, go through the harness itself:

```bash
docker run --rm --network none -v /path/to/cases:/cases:ro prahari-mask \
  harness run --outcome data_leakage --adapter /app/benchmark/adapter.py --cases /cases --out /tmp/score.json
```

`/path/to/cases` must hold `cases.jsonl` itself; the harness loads one file per run.

Without Docker, install the harness as its README says, then pass `--adapter <this repo>/benchmark/adapter.py`. The adapter needs a Java 21 JDK. The harness's own image has no Java, so use this one instead.

Last result: [results/public-text.md](results/public-text.md).

## Scope

The adapter uses the policy `STANDARD,SECRET`. `SECRET` is a normal policy option that is off in a new policy; person names need the gateway's model and are not included. The README lists [what is protected and what is not](../README.md#what-prahari-protects). Agent actions (`data_leakage_actions`) are not claimed: Prahari sits between an app and a model, and does not run or approve tool calls.
