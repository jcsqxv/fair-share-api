#!/bin/sh
# Runs when LocalStack is ready: the bucket the dev profile uses
awslocal s3 mb s3://fair-share-dev
