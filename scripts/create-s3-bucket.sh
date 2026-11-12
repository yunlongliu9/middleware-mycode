#!/usr/bin/env bash

cd $(git rev-parse --show-toplevel)

if [[ $# -ne 1 ]]; then
    echo "Usage: $0 <cip-host>"
    exit 1
fi

scp $1:/proj/i4mw/pub/code/misc/aufgabe2/MWTweetService.jar MWTweetService.jar

BUCKET_NAME="gruppe06-bucket"

aws s3api create-bucket --bucket $BUCKET_NAME --region eu-west-1 --create-bucket-configuration "LocationConstraint=eu-west-1"
aws s3api put-public-access-block --bucket $BUCKET_NAME --public-access-block-configuration "BlockPublicPolicy=false"
aws s3api put-bucket-policy --bucket $BUCKET_NAME --policy "{
    \"Version\": \"2012-10-17\",
    \"Statement\": [
        {
            \"Sid\": \"PublicReadGetObject\",
            \"Effect\": \"Allow\",
            \"Principal\": \"*\",
            \"Action\": [
                \"s3:GetObject\"
            ],
            \"Resource\": [
                \"arn:aws:s3:::$BUCKET_NAME/*\"
            ]
        }
    ]
}"
aws s3 cp MWTweetService.jar s3://$BUCKET_NAME/MWTweetService.jar
